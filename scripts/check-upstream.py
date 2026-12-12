"""Verify the latest stable Fabric pair for the current Minecraft release line."""
import hashlib
import json
import sys
import tempfile
import urllib.parse
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def fetch(url):
    request = urllib.request.Request(url, headers={"User-Agent": "OneForAll-EOS-Compatibility/1"})
    return urllib.request.urlopen(request, timeout=30)


def get_json(url):
    with fetch(url) as response:
        return json.load(response)


def main():
    game_versions = get_json("https://meta.fabricmc.net/v2/versions/game")
    games = [item["version"] for item in game_versions if item["stable"]]
    query = urllib.parse.urlencode({"loaders": json.dumps(["fabric"])})
    releases = get_json("https://api.modrinth.com/v2/project/polyplus/version?" + query)
    stable = [release for release in releases if release["version_type"] == "release"]
    game = next(game for game in games if any(game in release["game_versions"] for release in stable))
    release = next(release for release in stable if game in release["game_versions"])
    artifact = next(file for file in release["files"] if file["primary"])
    loaders = get_json("https://meta.fabricmc.net/v2/versions/loader/" + game)
    loader = next(entry["loader"]["version"] for entry in loaders if entry["loader"]["stable"])

    print(f"Minecraft {game}, PolyPlus {release['version_number']}, Fabric Loader {loader}")
    target = ROOT / "build/upstream/polyplus.jar"
    target.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=target.parent) as staging:
        temporary = Path(staging) / target.name
        with fetch(artifact["url"]) as response, temporary.open("wb") as output:
            sha512 = hashlib.sha512()
            while chunk := response.read(1024 * 1024):
                output.write(chunk)
                sha512.update(chunk)
        if sha512.hexdigest() != artifact["hashes"]["sha512"]:
            sys.exit("The download did not match its published hash.")
        temporary.replace(target)
    versions = get_json("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json")
    version = next(item for item in versions["versions"] if item["id"] == game)
    client = get_json(version["url"])["downloads"]["client"]
    with tempfile.TemporaryDirectory(dir=target.parent) as staging:
        temporary = Path(staging) / "minecraft-client.jar"
        with fetch(client["url"]) as response, temporary.open("wb") as output:
            digest = hashlib.sha1()
            while chunk := response.read(1024 * 1024):
                output.write(chunk)
                digest.update(chunk)
        if digest.hexdigest() != client["sha1"] or temporary.stat().st_size != client["size"]:
            sys.exit("Minecraft client artifact did not match the official manifest.")
        temporary.replace(target.parent / temporary.name)



if __name__ == "__main__":
    main()
