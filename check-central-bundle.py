#!/usr/bin/env python3
"""
Checks a central-publishing-maven-plugin bundle (central-bundle.zip) for the
problems Maven Central would reject it for, before it is uploaded. A rejected
upload still costs one of the limited monthly publications.

Usage: check-central-bundle.py path/to/central-bundle.zip
Exits non-zero if anything is wrong.
"""
import sys
import urllib.request
import xml.etree.ElementTree as ET
import zipfile
from collections import defaultdict

CENTRAL = "https://repo1.maven.org/maven2"
CHECKSUMS = (".md5", ".sha1", ".sha256", ".sha512")
REQUIRED = ("name", "description", "url", "licenses", "developers", "scm")
NS = "{http://maven.apache.org/POM/4.0.0}"

errors = []


def err(msg):
    errors.append(msg)
    print("ERROR: " + msg)


def child(elem, tag):
    if elem is None:
        return None
    found = elem.find(NS + tag)
    if found is None:
        found = elem.find(tag)
    return found


def text(elem, tag):
    c = child(elem, tag)
    return c.text.strip() if c is not None and c.text else None


def gav_path(g, a, v):
    return "%s/%s/%s/%s-%s.pom" % (g.replace(".", "/"), a, v, a, v)


def main(bundle):
    z = zipfile.ZipFile(bundle)
    names = [n for n in z.namelist() if not n.endswith("/")]
    print("%d files in %s" % (len(names), bundle))

    # 1. files Central does not want (local repository bookkeeping)
    for n in names:
        base = n.rsplit("/", 1)[-1]
        if base.startswith("maven-metadata") or base.startswith("_remote.repositories"):
            err("unexpected file in bundle: " + n)

    # 2. every directory must have a pom; every artifact signed and checksummed
    by_dir = defaultdict(list)
    for n in names:
        d, _, base = n.rpartition("/")
        by_dir[d].append(base)
    for d, files in sorted(by_dir.items()):
        fileset = set(files)
        if not any(f.endswith(".pom") for f in files):
            err("directory without .pom: " + d)
        for f in files:
            if f.endswith(CHECKSUMS) or f.endswith(".asc"):
                continue
            if f.startswith("maven-metadata") or f.startswith("_remote"):
                continue
            if f + ".asc" not in fileset:
                err("not signed (no .asc): %s/%s" % (d, f))
            for c in (".md5", ".sha1"):
                if f + c not in fileset:
                    err("no %s checksum: %s/%s" % (c, d, f))

    # 3. pom coordinates, parents, and required metadata
    poms = {}
    for n in names:
        if n.endswith(".pom"):
            poms[n] = ET.fromstring(z.read(n))

    remote_cache = {}

    def fetch_parent(path):
        if path in poms:
            return poms[path], "bundle"
        if path not in remote_cache:
            try:
                with urllib.request.urlopen(CENTRAL + "/" + path, timeout=30) as r:
                    remote_cache[path] = ET.fromstring(r.read())
            except Exception:
                remote_cache[path] = None
        return remote_cache[path], "central"

    for path, root in sorted(poms.items()):
        parent = child(root, "parent")
        g = text(root, "groupId") or text(parent, "groupId")
        a = text(root, "artifactId")
        v = text(root, "version") or text(parent, "version")
        if not (g and a and v) or "${" in (g + a + v):
            err("cannot determine coordinates of " + path)
            continue
        if gav_path(g, a, v) != path:
            err("%s declares %s:%s:%s" % (path, g, a, v))

        missing = [t for t in REQUIRED if child(root, t) is None]
        seen = set()
        while missing and parent is not None:
            ppath = gav_path(text(parent, "groupId"), text(parent, "artifactId"), text(parent, "version"))
            if ppath in seen:
                break
            seen.add(ppath)
            proot, where = fetch_parent(ppath)
            if proot is None:
                err("%s: parent %s is neither in the bundle nor on Central" % (path, ppath))
                break
            missing = [t for t in missing if child(proot, t) is None]
            parent = child(proot, "parent")
        if missing:
            err("%s: missing %s (also in its parents)" % (path, ", ".join(missing)))

    print("%d poms checked" % len(poms))
    if errors:
        print("%d problem(s) found: NOT uploading" % len(errors))
        return 1
    print("bundle looks OK")
    return 0


if __name__ == "__main__":
    if len(sys.argv) != 2:
        print(__doc__)
        sys.exit(2)
    sys.exit(main(sys.argv[1]))
