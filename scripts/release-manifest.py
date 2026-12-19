"""Write the exact bytes of a local release manifest, ready for owner signing."""
import argparse
import hashlib
import json
import re
from pathlib import Path
from zipfile import ZipFile

parser = argparse.ArgumentParser()
parser.add_argument("jar", type=Path)
parser.add_argument("output", type=Path)
args = parser.parse_args()
match = re.fullmatch(r"oneforall-eos-agent-([0-9]+\.[0-9]+\.[0-9]+(?:-[0-9A-Za-z]+(?:[.-][0-9A-Za-z]+)*)?)\.jar", args.jar.name)
if match is None:
    parser.error("expected oneforall-eos-agent-<semver>.jar")
artifact = args.jar.read_bytes()
profiles = json.loads((Path(__file__).resolve().parents[1] / "compatibility.json").read_bytes())
manifest = {
    "schemaVersion": 3,
    "version": match[1],
    "size": len(artifact),
    "sha256": hashlib.sha256(artifact).hexdigest(),
    "sha512": hashlib.sha512(artifact).hexdigest(),
    "file": args.jar.name,
    "realmsGuard": True,
    "dynamicRealmsGuard": True,
    "compatibility": [
        {key: profile[key] for key in ("minecraft", "loader", "minimumJava")}
        for profile in profiles
    ],
}
if "-" not in manifest["version"]:
    with ZipFile(args.jar) as jar:
        text = jar.read("oneforall-eos-public-client.properties").decode("ascii")
    origin = re.search(r"(?m)^apiUrl=(.*)$", text)
    deployment = re.search(r"(?m)^deploymentId=([0-9a-fA-F]{32})$", text)
    if origin is None or origin[1].replace(r"\:", ":") != "https://oneforall.tailbdaf19.ts.net" or deployment is None:
        parser.error("stable releases require the OneForAll production origin and deployment")
    manifest.update(schemaVersion=4, plusOrigin="https://oneforall.tailbdaf19.ts.net", eosDeploymentId=deployment[1])
args.output.write_bytes((json.dumps(manifest, indent=2) + "\n").encode("utf-8"))
