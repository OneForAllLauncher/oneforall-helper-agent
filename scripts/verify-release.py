"""Verify a reviewed publisher's signed release against its downloaded JAR."""
import argparse
import hashlib
import json
import re
import subprocess
from pathlib import Path

parser = argparse.ArgumentParser()
parser.add_argument("public_key", type=Path, help="publisher public key previously obtained from a trusted channel")
parser.add_argument("manifest", type=Path)
parser.add_argument("jar", type=Path)
args = parser.parse_args()
subprocess.run(["minisign", "-Vm", str(args.manifest), "-x", str(args.manifest) + ".minisig",
                "-p", str(args.public_key), "-q"], check=True)
manifest = json.loads(args.manifest.read_bytes())
if manifest["schemaVersion"] not in (2, 3) or manifest.get("realmsGuard") is not True:
    parser.error("unsupported manifest")
if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+(?:-[0-9A-Za-z]+(?:[.-][0-9A-Za-z]+)*)?", manifest["version"]):
    parser.error("invalid release version")
if args.jar.name != manifest["file"] or args.jar.name != f"oneforall-eos-agent-{manifest['version']}.jar":
    parser.error("file does not match the signed release")
artifact = args.jar.read_bytes()
if (len(artifact) != manifest["size"] or hashlib.sha256(artifact).hexdigest() != manifest["sha256"]
        or hashlib.sha512(artifact).hexdigest() != manifest["sha512"]):
    parser.error("artifact integrity check failed")
print(f"Verified {args.jar.name}")
