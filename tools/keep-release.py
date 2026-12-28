#!/usr/bin/env python3
"""Keeps what is needed to read a crash report of a release, right after it is built.

    ./gradlew :app:assembleRelease
    tools/keep-release.py                      # or: --apk path/to/the/signed.apk --out DIR

Writes to ~/mack-releases/v<version>/ (or --out):
    Mack-Web-Browser-v<version>.apk   the APK as given
    mapping.txt                       R8's names back to the source names (`retrace mapping.txt trace.txt`)
    native-symbols.zip                the native libraries before stripping (for `ndk-stack -sym`)
    BUILD-INFO.txt                    version, commit, filter library revisions, hashes of the Rust libraries
    SHA256SUMS                        of the four files above

It refuses a mapping or a symbol file that is not from the same build as the APK, and never overwrites a kept release.
It signs nothing and reads no keys or passwords: it opens only the build outputs, the filter source record and git's commit id.
"""
import argparse, glob, hashlib, io, json, os, re, shutil, struct, subprocess, sys, zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))

def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for block in iter(lambda: f.read(1 << 20), b""): h.update(block)
    return h.hexdigest()

def build_id(data):
    """The GNU build id of a 64-bit little-endian ELF file, or None."""
    if data[:6] != b"\x7fELF\x02\x01": return None
    shoff, = struct.unpack_from("<Q", data, 0x28)
    size, count = struct.unpack_from("<HH", data, 0x3a)
    for i in range(count):
        _, kind, _, _, offset, length = struct.unpack_from("<IIQQQQ", data, shoff + i * size)
        if kind != 7: continue  # not a note
        at, end = offset, offset + length
        while at + 12 <= end:
            name_len, desc_len, note = struct.unpack_from("<III", data, at)
            name_at = at + 12
            desc_at = name_at + (name_len + 3 & ~3)
            if note == 3 and data[name_at:name_at + name_len] == b"GNU\0": return data[desc_at:desc_at + desc_len].hex()
            at = desc_at + (desc_len + 3 & ~3)
    return None

def version_of(apk_dir):
    try:
        with open(os.path.join(apk_dir, "output-metadata.json"), encoding="utf-8") as f: e = json.load(f)["elements"][0]
        return e["versionName"], e["versionCode"]
    except (OSError, KeyError, IndexError, ValueError):
        return None, None

def git(root, *args):
    r = subprocess.run(["git", "-C", root, *args], capture_output=True, text=True)
    return r.stdout.strip() if r.returncode == 0 else ""

def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--root", default=ROOT, help="the checkout that was built (default: this one)")
    ap.add_argument("--apk", help="the APK that is published (default: the one Gradle built)")
    ap.add_argument("--version", help="only when it cannot be read from the build")
    ap.add_argument("--out", help="where to keep it (default: ~/mack-releases/v<version>)")
    a = ap.parse_args()
    root = os.path.abspath(a.root)
    build = os.path.join(root, "app", "build")
    apk_dir = os.path.join(build, "outputs", "apk", "release")
    apk = os.path.abspath(a.apk) if a.apk else os.path.join(apk_dir, "app-release.apk")
    mapping = os.path.join(build, "outputs", "mapping", "release", "mapping.txt")
    libs = glob.glob(os.path.join(build, "intermediates", "merged_native_libs", "release", "**", "lib"), recursive=True)
    for path, what in ((apk, "release APK"), (mapping, "mapping.txt")):
        if not os.path.isfile(path): sys.exit("No %s at %s. Build the release first." % (what, path))
    if len(libs) != 1: sys.exit("The unstripped native libraries are not where expected under %s. Build the release first." % build)
    libs = libs[0]

    with open(mapping, encoding="utf-8", errors="replace") as f:
        head = f.read(4096)
    map_id = re.search(r"^# pg_map_id: (\S+)", head, re.M)
    if not map_id: sys.exit("mapping.txt has no pg_map_id line.")
    map_id = map_id.group(1)

    symbols = []  # (name in the zip, file)
    with zipfile.ZipFile(apk) as z:
        ids = set()
        for name in z.namelist():
            if re.fullmatch(r"classes\d*\.dex", name):
                ids.update(m.decode() for m in re.findall(rb'"pg-map-id":"([0-9a-f]+)"', z.read(name)))
        if ids != {map_id}:
            sys.exit("This mapping.txt (id %s) is not the APK's (%s). Keep it from the same build." % (map_id, ", ".join(sorted(ids)) or "none found"))
        shipped = [n for n in z.namelist() if re.fullmatch(r"lib/[^/]+/[^/]+\.so", n)]
        for name in shipped:
            full = os.path.join(libs, *name.split("/")[1:])
            if not os.path.isfile(full): sys.exit("No unstripped copy of %s." % name)
            with open(full, "rb") as f: ours = build_id(f.read())
            theirs = build_id(z.read(name))
            if theirs and ours != theirs: sys.exit("The unstripped %s is from another build than the APK's." % name)
            if not theirs: print("note: %s has no build id, so its symbols cannot be checked" % name)
            symbols.append(("/".join(name.split("/")[1:]), full))
    if not symbols: sys.exit("The APK has no native libraries.")

    version, code = version_of(apk_dir)
    version = a.version or version
    if not version or not re.fullmatch(r"[0-9A-Za-z._-]+", version): sys.exit("The version cannot be read; pass --version.")
    out = os.path.abspath(a.out or os.path.expanduser(os.path.join("~", "mack-releases", "v" + version)))
    if os.path.exists(out) and os.listdir(out): sys.exit("%s already holds files. A kept release is not overwritten." % out)

    info = ["version: %s (%s)" % (version, code), "commit of the checkout: %s%s" % (git(root, "rev-parse", "HEAD") or "unknown",
            " with uncommitted changes" if git(root, "status", "--porcelain", "--untracked-files=no") else ""), "R8 mapping id: " + map_id]
    try:
        with open(os.path.join(root, "shields", "filter-sources.json"), encoding="utf-8") as f: sources = json.load(f)
        info += ["adblock-rust: " + sources["adblock_rust"]["version"], "uBlock Origin commit (resources.json): " + sources["ublock"]["commit"]]
    except (OSError, KeyError, ValueError):
        print("note: shields/filter-sources.json could not be read")
    # The static Rust libraries are built on the owner's machine and differ between machines, so their hashes are noted per release.
    for lib in sorted(glob.glob(os.path.join(root, "shields", "src", "main", "rustlibs", "*", "*.a"))):
        info.append("sha256 %s  %s" % (sha256(lib), os.path.relpath(lib, root).replace(os.sep, "/")))

    os.makedirs(out, exist_ok=True)
    name = "Mack-Web-Browser-v%s.apk" % version
    shutil.copyfile(apk, os.path.join(out, name))
    shutil.copyfile(mapping, os.path.join(out, "mapping.txt"))
    with zipfile.ZipFile(os.path.join(out, "native-symbols.zip"), "w", zipfile.ZIP_DEFLATED) as z:
        for arc, full in symbols: z.write(full, arc)
    with open(os.path.join(out, "BUILD-INFO.txt"), "w", encoding="utf-8") as f: f.write("\n".join(info) + "\n")
    with open(os.path.join(out, "SHA256SUMS"), "w", encoding="utf-8") as f:
        for n in (name, "mapping.txt", "native-symbols.zip", "BUILD-INFO.txt"): f.write("%s  %s\n" % (sha256(os.path.join(out, n)), n))
    print("kept in " + out)

if __name__ == "__main__":
    main()
