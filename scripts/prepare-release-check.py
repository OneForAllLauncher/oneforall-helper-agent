"""Prepare verified inputs for the modern Fabric and legacy Ornithe release checks."""
import hashlib
import json
import os
import shutil
import subprocess
import urllib.request
from pathlib import Path
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
POLYPLUS = {
    "1.8.9": "49d9b9ef6bbaea994b20442e3fe497af9072a2f374324510e2f7330caa97d3811ccf87bb3f173530acde9c11fa39e13bd69b7845dbb74ab8f9f85fd56d352232",
    "26.4": "8151ea866e27ec0add3c36d0b8189e828df9afa8d02dfaca1bfddfc3c6d89efb665c344b0657ce42216bb42da9c2d3a36b9f873f192c9e5e17fb91efb764c75d",
}
ORNITHE_LIBRARIES = {
    "net.fabricmc:fabric-loader:0.20.1": "d0c5a082e07410aaff9de7ab196aa6b4236002870f9ba3ad5c1260fcce5110ad",
    "net.ornithemc:calamus-intermediary-gen2:1.8.9": "470806c5774277215528e8c0597212498f335907b7678d76b7f6f22a8e007bab",
    "org.ow2.asm:asm:9.10.1": "ed825d10ab1399c8c0cb669e688cf0c8c82629b4c8399b58352b68e92ca10fcb",
    "org.ow2.asm:asm-tree:9.10.1": "3dfb0d5b6a106cd40b5b250e39935fbf2f927f4477546a5369a3ac609cf0506b",
    "org.ow2.asm:asm-commons:9.10.1": "6d0abefb7cbf972ea16edb37ec14835372505063a45f976ab7ea889ed9497895",
    "org.ow2.asm:asm-analysis:9.10.1": "dede75a21306b65974ecd8f87114ff6970f09fb794157a4ca09ab25c888c2bfc",
    "org.ow2.asm:asm-util:9.10.1": "1bb99d091fba2597dc6d51193e9bbcf0d8447e7ed96bd8f0198b18152f09655c",
}


def fetch(url):
    request = urllib.request.Request(url, headers={"User-Agent": "OneForAll-EOS-Compatibility/1"})
    return urllib.request.urlopen(request, timeout=45)


def read_json(url):
    with fetch(url) as source:
        return json.load(source)


def download(url, target, algorithm, expected):
    if target.is_file():
        with target.open("rb") as stream:
            if hashlib.file_digest(stream, algorithm).hexdigest() == expected:
                return
    temporary = target.with_suffix(".part")
    with fetch(url) as source, temporary.open("wb") as stream:
        shutil.copyfileobj(source, stream)
    with temporary.open("rb") as stream:
        actual = hashlib.file_digest(stream, algorithm).hexdigest()
    if actual != expected:
        temporary.unlink()
        raise RuntimeError(f"Download hash failed for {target.name}")
    temporary.replace(target)


def require_class(jar, entry, digest):
    with ZipFile(jar) as archive:
        actual = hashlib.sha256(archive.read(entry)).hexdigest()
    if actual != digest:
        raise RuntimeError(f"Unexpected Realms class in {jar.name}")


def remap_ornithe(folder):
    libraries = folder / "libraries"
    libraries.mkdir(exist_ok=True)
    paths = []
    for coordinate, digest in ORNITHE_LIBRARIES.items():
        group, artifact, version = coordinate.split(":")
        target = libraries / f"{artifact}-{version}.jar"
        path = f"{group.replace('.', '/')}/{artifact}/{version}/{target.name}"
        download(f"https://meta.polyfrost.org/maven/{path}", target, "sha256", digest)
        paths.append(str(target))
    subprocess.run(
        ["java", "-Dfabric.runtimeMappingNamespace=intermediary", "-cp", os.pathsep.join(paths),
         ROOT / "scripts/RemapOrnithe.java", folder],
        check=True, cwd=folder,
    )


def main():
    versions = read_json("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json")
    versions = {entry["id"]: entry["url"] for entry in versions["versions"]}
    profiles = {row["minecraft"]: row for row in json.loads((ROOT / "compatibility.json").read_bytes())}
    for version, digest in POLYPLUS.items():
        folder = ROOT / "build/release-check" / version
        folder.mkdir(parents=True, exist_ok=True)
        source = read_json(versions[version])
        client = source["downloads"]["client"]
        download(client["url"], folder / "client.jar", "sha1", client["sha1"])
        mod = read_json(f"https://api.modrinth.com/v2/version_file/{digest}?algorithm=sha512")
        asset = next(asset for asset in mod["files"] if asset["hashes"]["sha512"] == digest)
        download(asset["url"], folder / "polyplus.jar", "sha512", digest)
        profile = profiles[version]
        original = folder / "client.jar"
        if profile["loader"] == "ornithe":
            realms = next(item["downloads"]["artifact"] for item in source["libraries"]
                          if item.get("downloads", {}).get("artifact", {}).get("path") == profile["realmsLibrary"])
            original = folder / "realms.jar"
            download(realms["url"], original, "sha1", realms["sha1"])
            remap_ornithe(folder)
            require_class(folder / "runtime.jar", profile["realmsClass"], profile["realmsRuntimeSha256"])
        require_class(original, profile["realmsClass"], profile["realmsSha256"])

    # Test the latest official client without adding a version-specific fingerprint.
    latest = read_json("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json")["latest"]["release"]
    folder = ROOT / "build/release-check" / latest
    folder.mkdir(parents=True, exist_ok=True)
    metadata = read_json(versions[latest])
    client = metadata["downloads"]["client"]
    download(client["url"], folder / "client.jar", "sha1", client["sha1"])


if __name__ == "__main__":
    main()
