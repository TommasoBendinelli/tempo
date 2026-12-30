package org.tbend.agent

import android.app.Activity
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The agent API shared by these apps (see AGENT-API.md). Copy this file unchanged; the app registers its
 * commands in Application.onCreate with Agent.register(...) and declares AgentProvider (authority
 * "${applicationId}.agent", exported) and AgentActivity (exported, translucent) in its manifest.
 */
class AgentCommand(
    val name: String,
    /** e.g. "query or id, start_s?" */
    val args: String,
    val description: String,
    /** true: needs AgentActivity (opens a screen or starts playback from the background). */
    val needsActivity: Boolean = false,
    /** false: runs on the caller's thread (network or disk work); it must then post UI/player work itself. */
    val mainThread: Boolean = true,
    /** Returns a JSONObject/JSONArray/String/Number/Boolean or null. */
    val run: (Context, JSONObject) -> Any?,
)

class AgentError(message: String) : Exception(message)

object Agent {
    private val commands = linkedMapOf<String, AgentCommand>()
    private val main = Handler(Looper.getMainLooper())

    fun register(vararg list: AgentCommand) { list.forEach { commands[it.name] = it } }

    fun command(name: String): AgentCommand? = commands[name]

    fun help(context: Context): JSONObject {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        return JSONObject().put("app", context.applicationInfo.loadLabel(context.packageManager).toString())
            .put("package", context.packageName).put("version", info.versionName)
            .put("content", "adb shell content call --uri content://${context.packageName}.agent --method <command> --arg '<json>'")
            .put("activity", "adb shell am start -n ${context.packageName}/org.tbend.agent.AgentActivity --es command <command> --es arg '<json>'")
            .put("commands", JSONArray(commands.values.map {
                JSONObject().put("name", it.name).put("args", it.args).put("description", it.description)
                    .put("needs_activity", it.needsActivity)
            }))
    }

    /** Runs a command on the main thread and waits for it (at most 10 s). */
    fun run(context: Context, name: String, arg: JSONObject): Any? {
        if (name == "help") return help(context)
        val command = commands[name] ?: throw AgentError("unknown command '$name'; call help for the list")
        if (!command.mainThread || Looper.myLooper() == Looper.getMainLooper()) return command.run(context, arg)
        var result: Any? = null
        var failure: Throwable? = null
        val done = CountDownLatch(1)
        main.post {
            try { result = command.run(context, arg) } catch (t: Throwable) { failure = t } finally { done.countDown() }
        }
        if (!done.await(10, TimeUnit.SECONDS)) throw AgentError("'$name' did not finish within 10 s")
        failure?.let { throw it }
        return result
    }

    /** Runs block on the main thread and waits for its result (for commands that run off it). */
    fun <T> onMain(block: () -> T): T {
        if (Looper.myLooper() == Looper.getMainLooper()) return block()
        var result: Result<T>? = null
        val done = CountDownLatch(1)
        main.post { result = runCatching(block); done.countDown() }
        if (!done.await(10, TimeUnit.SECONDS)) throw AgentError("the app did not answer within 10 s")
        return result!!.getOrThrow()
    }

    fun parse(arg: String?): JSONObject = when {
        arg.isNullOrBlank() -> JSONObject()
        arg.trim().startsWith("{") -> JSONObject(arg)
        else -> JSONObject().put("query", arg)  // a bare word: the common case of a search/title
    }

    /** Matching for titles: lowercase without accents. */
    fun fold(text: String): String =
        java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFKD).replace(Regex("\\p{M}+"), "").lowercase()

    /** Picks an item by "id" or "query" (every word in the title); throws a helpful error. */
    fun <T> find(arg: JSONObject, items: List<T>, id: (T) -> String, title: (T) -> String): T {
        arg.optString("id").takeIf { it.isNotEmpty() }?.let { wanted -> items.firstOrNull { id(it) == wanted }?.let { return it } }
        val words = fold(arg.optString("query", arg.optString("title"))).split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) throw AgentError("give an id or a query (words of the title); use list")
        val matches = items.filter { item -> fold(title(item)).let { t -> words.all { it in t } } }
        return matches.minByOrNull { if (fold(title(it)) == words.joinToString(" ")) 0 else 1 }
            ?: throw AgentError("nothing called '${words.joinToString(" ")}'; use list")
    }
}

/** content://<applicationId>.agent — call(method = command, arg = JSON). */
class AgentProvider : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val context = context!!
        val out = Bundle()
        try {
            if (method == "allow" || method == "deny") {
                if (Binder.getCallingUid() !in setOf(Process.ROOT_UID, Process.SHELL_UID)) throw AgentError("only adb can change who may call")
                val prefs = context.getSharedPreferences("agent_api", Context.MODE_PRIVATE)
                val allowed = prefs.getStringSet("allowed", emptySet())!!.toMutableSet()
                if (method == "allow") allowed += arg.orEmpty().trim() else allowed -= arg.orEmpty().trim()
                prefs.edit().putStringSet("allowed", allowed).apply()
                return out.apply { putBoolean("ok", true); putString("result", JSONArray(allowed.sorted()).toString()) }
            }
            checkCaller(context)
            // A call can arrive while the app is still starting (providers answer before Application.onCreate
            // has finished, where the commands are registered): one round on the main thread waits for it.
            Agent.onMain { }
            val result = Agent.run(context, method, Agent.parse(arg))
            out.putBoolean("ok", true)
            out.putString("result", when (result) { null -> "{}"; is String -> JSONObject.quote(result); else -> result.toString() })
        } catch (e: Throwable) {
            out.putBoolean("ok", false)
            out.putString("error", e.message ?: e.toString())
        }
        return out
    }

    private fun checkCaller(context: Context) {
        val uid = Binder.getCallingUid()
        if (uid == Process.ROOT_UID || uid == Process.SHELL_UID || uid == Process.myUid()) return
        val pm = context.packageManager
        if (pm.checkSignatures(uid, Process.myUid()) == PackageManager.SIGNATURE_MATCH) return
        val allowed = context.getSharedPreferences("agent_api", Context.MODE_PRIVATE).getStringSet("allowed", emptySet())!!
        if (pm.getPackagesForUid(uid).orEmpty().any { it in allowed }) return
        throw AgentError("not allowed: allow this app from adb with --method allow --arg <package>")
    }

    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
}

/** am start -n <pkg>/org.tbend.agent.AgentActivity --es command <name> --es arg '<json>': runs it in the foreground. */
class AgentActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val name = intent.getStringExtra("command") ?: "help"
        try {
            Agent.run(this, name, Agent.parse(intent.getStringExtra("arg")))
        } catch (e: Throwable) {
            android.util.Log.w("AgentApi", "command $name failed: ${e.message}")
        }
        finish()
    }
}
