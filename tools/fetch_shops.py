#!/usr/bin/env python3
"""Fetches app/src/main/assets/shops.tsv: the shops of Switzerland from OpenStreetMap (© OpenStreetMap contributors, ODbL).

Tempo looks for the nearest ones on the phone itself, so nobody is told where the user is; this asks for the whole country.
Run it again now and then. Columns: kind, name (the chain, or the shop's own), latitude, longitude, street and town.
"""
import collections, json, pathlib, subprocess, sys

KINDS = {("shop", "supermarket"): "supermarket", ("shop", "convenience"): "convenience", ("shop", "doityourself"): "diy", ("shop", "hardware"): "diy",
         ("shop", "chemist"): "drugstore", ("amenity", "pharmacy"): "pharmacy", ("shop", "department_store"): "department store",
         ("shop", "electronics"): "electronics", ("shop", "sports"): "sports", ("shop", "furniture"): "furniture", ("shop", "garden_centre"): "garden",
         ("shop", "bakery"): "bakery", ("shop", "pet"): "pet shop", ("shop", "stationery"): "stationery", ("amenity", "post_office"): "post office"}
SERVERS = ["https://overpass-api.de/api/interpreter", "https://overpass.kumi.systems/api/interpreter"]


def fetch():
    parts = "".join(f'nwr["{k}"="{v}"](area.a);' for k, v in KINDS)
    query = f'[out:json][timeout:170];area["ISO3166-1"="CH"][admin_level=2]->.a;({parts});out center tags;'
    for server in SERVERS:
        try:
            # curl, for the system's certificates.
            answer = subprocess.run(["curl", "-sS", "--fail", "--max-time", "200", "-A", "shop-list/1.0", "--data-urlencode", "data=" + query, server],
                                    capture_output=True, text=True, check=True)
            return json.loads(answer.stdout)["elements"]
        except Exception as error:
            print(server, error, file=sys.stderr)
    sys.exit("no server answered")


rows = set()
for e in fetch():
    tags, at = e.get("tags", {}), e.get("center", e)
    kind = next(kind for (k, v), kind in KINDS.items() if tags.get(k) == v)
    name = tags.get("brand") or tags.get("name") or tags.get("operator") or ""
    if "lat" not in at or not name and kind not in ("pharmacy", "post office"):
        continue
    street = " ".join(filter(None, (tags.get("addr:street"), tags.get("addr:housenumber"))))
    where = ", ".join(filter(None, (street, tags.get("addr:city"))))
    clean = lambda text: " ".join(text.replace("\t", " ").split())
    rows.add((kind, clean(name or kind.capitalize()), f"{at['lat']:.5f}", f"{at['lon']:.5f}", clean(where)))
if len(rows) < 5000:
    sys.exit(f"only {len(rows)} shops: something is wrong, the old list stays")
out = pathlib.Path(__file__).parent.parent / "app/src/main/assets/shops.tsv"
out.write_text("".join("\t".join(row) + "\n" for row in sorted(rows)))
print(len(rows), "shops,", out.stat().st_size // 1024, "KB;", collections.Counter(r[0] for r in rows).most_common())
print(collections.Counter(r[1] for r in rows if r[0] == "supermarket").most_common(25))
