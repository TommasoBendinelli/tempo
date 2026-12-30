import Cocoa
import WebKit

@MainActor
final class Tempo: NSObject, NSApplicationDelegate, NSWindowDelegate, WKScriptMessageHandlerWithReply, WKNavigationDelegate {
    let phone = Phone()
    let window = NSWindow(contentRect: NSRect(x: 0, y: 0, width: 1220, height: 800),
                          styleMask: [.titled, .closable, .resizable, .miniaturizable, .fullSizeContentView],
                          backing: .buffered, defer: false)
    var web: WKWebView!
    let index = Bundle.main.resourceURL!.appending(path: "ui/index.html")
    /// Copies of what the phone last said, only for this user.
    let folder: URL = {
        let name = ProcessInfo.processInfo.environment["TEMPO_DATA"]
        let url = name.map { URL(fileURLWithPath: $0) } ?? URL.applicationSupportDirectory.appending(path: "Tempo")
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true, attributes: [.posixPermissions: 0o700])
        return url
    }()

    func applicationDidFinishLaunching(_ notification: Notification) {
        menus()
        let config = WKWebViewConfiguration()
        config.websiteDataStore = .nonPersistent()
        config.userContentController.addScriptMessageHandler(self, contentWorld: .page, name: "tempo")
        web = WKWebView(frame: .zero, configuration: config)
        web.navigationDelegate = self
        web.underPageBackgroundColor = .windowBackgroundColor
        web.setValue(false, forKey: "drawsBackground")
        window.title = "Tempo"
        window.titleVisibility = .hidden
        window.titlebarAppearsTransparent = true
        window.minSize = NSSize(width: 820, height: 560)
        window.contentView = web
        window.isReleasedWhenClosed = false
        window.delegate = self
        web.loadFileURL(index, allowingReadAccessTo: index.deletingLastPathComponent())
#if TESTING
        NSApp.setActivationPolicy(.accessory)
        window.setContentSize(NSSize(width: 1220, height: 800))
        if ProcessInfo.processInfo.environment["TEMPO_DARK"] != nil { window.appearance = NSAppearance(named: .darkAqua) }
        window.orderBack(nil)
#else
        window.center()
        window.setFrameAutosaveName("Tempo")
        window.makeKeyAndOrderFront(nil)
        NSApp.activate(ignoringOtherApps: true)
#endif
    }

    func applicationShouldHandleReopen(_ app: NSApplication, hasVisibleWindows: Bool) -> Bool {
        window.makeKeyAndOrderFront(nil)
        return true
    }

    func applicationDidBecomeActive(_ notification: Notification) { page("wake()") }

    private func page(_ script: String) { web?.evaluateJavaScript(script, completionHandler: nil) }

    // MARK: Menus

    private func menus() {
        let bar = NSMenu()
        func menu(_ name: String, _ items: [NSMenuItem]) {
            let entry = bar.addItem(withTitle: name, action: nil, keyEquivalent: "")
            let sub = NSMenu(title: name)
            items.forEach(sub.addItem)
            entry.submenu = sub
        }
        func item(_ title: String, _ action: Selector, _ key: String = "") -> NSMenuItem { NSMenuItem(title: title, action: action, keyEquivalent: key) }
        func tell(_ title: String, _ script: String, _ key: String = "") -> NSMenuItem {
            let item = NSMenuItem(title: title, action: #selector(chosen(_:)), keyEquivalent: key)
            item.target = self
            item.representedObject = script
            return item
        }
        menu("Tempo", [item("About Tempo", #selector(NSApp.orderFrontStandardAboutPanel(_:))), .separator(),
                       item("Hide Tempo", #selector(NSApp.hide(_:)), "h"), .separator(),
                       item("Quit Tempo", #selector(NSApp.terminate(_:)), "q")])
        menu("File", [tell("New Entry", "menu('new')", "n"), item("Close", #selector(NSWindow.performClose(_:)), "w")])
        menu("Edit", [item("Undo", Selector(("undo:")), "z"), item("Redo", Selector(("redo:")), "Z"), .separator(),
                      item("Cut", #selector(NSText.cut(_:)), "x"), item("Copy", #selector(NSText.copy(_:)), "c"),
                      item("Paste", #selector(NSText.paste(_:)), "v"), item("Select All", #selector(NSText.selectAll(_:)), "a"), .separator(),
                      tell("Find…", "menu('find')", "f")])
        menu("View", [tell("Day", "menu('day')", "1"), tell("Week", "menu('week')", "2"), tell("Month", "menu('month')", "3"),
                      tell("Schedule", "menu('schedule')", "4"), tell("Reminders", "menu('reminders')", "5"), .separator(),
                      tell("Go to Today", "menu('today')", "t"), tell("Refresh", "menu('refresh')", "r"), .separator(),
                      item("Enter Full Screen", #selector(NSWindow.toggleFullScreen(_:)))])
        let windows = [item("Minimize", #selector(NSWindow.performMiniaturize(_:)), "m"), item("Zoom", #selector(NSWindow.performZoom(_:)))]
        menu("Window", windows)
        NSApp.mainMenu = bar
    }

    @objc func chosen(_ item: NSMenuItem) {
        window.makeKeyAndOrderFront(nil)
        page(item.representedObject as! String)
    }

    // MARK: What the page asks for

    func userContentController(_ controller: WKUserContentController, didReceive message: WKScriptMessage,
                               replyHandler: @escaping @MainActor @Sendable (Any?, String?) -> Void) {
        guard let body = message.body as? [String: Any], let op = body["op"] as? String else { return replyHandler(nil, "unknown") }
        switch op {
        case "phone":
            phone.call(body["method"] as? String ?? "", body["arg"] as? String ?? "{}", patient: body["patient"] as? Bool ?? false) { result in
                DispatchQueue.main.async {
                    switch result {
                    case .success(let json): replyHandler(json, nil)
                    case .failure(.away): replyHandler(nil, "away")
                    case .failure(.said(let why)): replyHandler(nil, why)
                    }
                }
            }
        case "load":
            replyHandler(file(body).flatMap { try? String(contentsOf: $0, encoding: .utf8) } ?? NSNull(), nil)
        case "save":
            if let url = file(body), let text = body["text"] as? String {
                try? Data(text.utf8).write(to: url, options: .atomic)
                try? FileManager.default.setAttributes([.posixPermissions: 0o600], ofItemAtPath: url.path)
            }
            replyHandler(nil, nil)
        case "drag":
            if let event = NSApp.currentEvent { window.performDrag(with: event) }
            replyHandler(nil, nil)
        case "zoom":
            window.performZoom(nil)
            replyHandler(nil, nil)
        case "open":
            if let url = (body["url"] as? String).flatMap(URL.init(string:)), ["http", "https"].contains(url.scheme) { NSWorkspace.shared.open(url) }
            replyHandler(nil, nil)
        default:
            replyHandler(nil, "unknown")
        }
    }

    private func file(_ body: [String: Any]) -> URL? {
        guard let name = body["name"] as? String, name.range(of: "^[a-z0-9-]+$", options: .regularExpression) != nil else { return nil }
        return folder.appending(path: name + ".json")
    }

    /// Only Tempo's own page is ever shown here.
    func webView(_ webView: WKWebView, decidePolicyFor action: WKNavigationAction) async -> WKNavigationActionPolicy {
        action.request.url?.isFileURL == true ? .allow : .cancel
    }

    func webViewWebContentProcessDidTerminate(_ webView: WKWebView) { webView.reload() }

#if TESTING
    /// Runs the steps of TEMPO_STEPS ([{js, wait, shot}]) on the page and quits.
    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        Task {
            let path = ProcessInfo.processInfo.environment["TEMPO_STEPS"]!
            let steps = try! JSONSerialization.jsonObject(with: Data(contentsOf: URL(fileURLWithPath: path))) as! [[String: Any]]
            for step in steps {
                if let js = step["js"] as? String {
                    do {
                        let said = try await web.callAsyncJavaScript(js, contentWorld: .page)
                        if let said, !(said is NSNull) { print(said) }
                    } catch { print("FAILED", js.prefix(80), (error as NSError).userInfo["WKJavaScriptExceptionMessage"] ?? error) }
                }
                try? await Task.sleep(for: .seconds(step["wait"] as? Double ?? 0.3))
                if let shot = step["shot"] as? String, let image = try? await web.takeSnapshot(configuration: nil),
                   let tiff = image.tiffRepresentation, let png = NSBitmapImageRep(data: tiff)?.representation(using: .png, properties: [:]) {
                    try? png.write(to: URL(fileURLWithPath: shot))
                }
            }
            exit(0)
        }
    }
#endif
}

// Days before months and 24 hours in the date fields, as everywhere else in Tempo, whatever the Mac's region.
UserDefaults.standard.set("en_GB", forKey: "AppleLocale")
UserDefaults.standard.set(["en-GB"], forKey: "AppleLanguages")

MainActor.assumeIsolated {
    let tempo = Tempo() // the application only holds it weakly; run() keeps this scope alive
    NSApplication.shared.delegate = tempo
    withExtendedLifetime(tempo) { NSApplication.shared.run() }
}
