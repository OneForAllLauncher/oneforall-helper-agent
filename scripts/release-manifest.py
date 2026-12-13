"""Write the exact bytes of a local release manifest, ready for owner signing."""
import argparse
import hashlib
import json
import re
from pathlib import Path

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
    "compatibility": [
        {key: profile[key] for key in ("minecraft", "loader", "minimumJava")}
        for profile in profiles
    ],
}
args.output.write_bytes((json.dumps(manifest, indent=2) + "\n").encode("utf-8"))
