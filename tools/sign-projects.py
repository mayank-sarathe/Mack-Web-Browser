#!/usr/bin/env python3
"""Signs the "More from Dynamic Mack" list (docs/projects.json), so that Mack accepts it from GitHub.

    tools/sign-projects.py keygen    once: makes your key pair; the public half goes into the app, the private half stays with you
    tools/sign-projects.py sign      after every change of docs/projects.json: writes docs/projects.json.sig
    tools/sign-projects.py verify    checks the signature with the public key that is in the app (no private key needed)

The private key is kept in ~/.config/mack/projects-key.pem unless --key names another file. It is encrypted with a passphrase that
openssl asks for; this tool never sees it. Keep a backup of the file and the passphrase: with a new key, only app versions released
after the change accept your lists. Needs the `openssl` command.
"""
import argparse, base64, os, subprocess, sys, tempfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
LIST = os.path.join(ROOT, "docs", "projects.json")
SIG = LIST + ".sig"
COPY = os.path.join(ROOT, "ui", "src", "main", "assets", "projects.json")
PUB = os.path.join(ROOT, "ui", "src", "main", "assets", "projects.pub")
DEFAULT_KEY = os.path.join("~", ".config", "mack", "projects-key.pem")
HEADER = ("# The public key that signed project lists are checked with. Written by `tools/sign-projects.py keygen`.\n"
          "# This is the public half only; never put a private key in this repository.\n")

def openssl(*args, **kw):
    try:
        return subprocess.run(["openssl", *args], check=True, **kw)
    except FileNotFoundError:
        sys.exit("The openssl command is not installed.")
    except subprocess.CalledProcessError:
        sys.exit("openssl failed (see its message above).")

def built_in_key():
    with open(PUB, encoding="ascii") as f:
        return "".join(l.strip() for l in f if not l.startswith("#"))

def private_key_path(path):
    path = os.path.realpath(os.path.expanduser(path))
    if os.path.commonpath([path, os.path.realpath(ROOT)]) == os.path.realpath(ROOT):
        sys.exit("The private key must be outside this repository.")
    return path

def keygen(a):
    key = private_key_path(a.key)
    if os.path.exists(key):
        sys.exit("%s already exists. It is not overwritten." % key)
    if built_in_key() and not a.replace:
        sys.exit("The app already has a public key. A new one means released versions no longer accept your lists; pass --replace to do it anyway.")
    os.makedirs(os.path.dirname(key), mode=0o700, exist_ok=True)
    os.umask(0o077)
    print("openssl asks for a new passphrase (twice), then once more to read the public half.")
    made = False
    try:
        openssl("genpkey", "-algorithm", "EC", "-pkeyopt", "ec_paramgen_curve:prime256v1", "-aes-256-cbc", "-out", key)
        os.chmod(key, 0o600)
        der = openssl("pkey", "-in", key, "-pubout", "-outform", "DER", stdout=subprocess.PIPE).stdout
        made = True
    finally:
        # A mistyped passphrase must not leave a key that was never put into the app (it did not exist before this run).
        if not made and os.path.exists(key):
            os.remove(key)
            print("No key was kept. Run keygen again.")
    with open(PUB, "w", encoding="ascii") as f:
        f.write(HEADER + base64.b64encode(der).decode() + "\n")
    print("private key: %s (keep it and its passphrase safe; do not copy it into the repository)" % key)
    print("public key written to %s: commit that file" % os.path.relpath(PUB, ROOT))

def check(signature):
    """True when `signature` is the built-in key's signature of the list."""
    with tempfile.TemporaryDirectory() as d:
        pub, sig = os.path.join(d, "pub.der"), os.path.join(d, "list.sig")
        with open(pub, "wb") as f: f.write(base64.b64decode(built_in_key()))
        with open(sig, "wb") as f: f.write(signature)
        return subprocess.run(["openssl", "dgst", "-sha256", "-keyform", "DER", "-verify", pub, "-signature", sig, LIST],
                              stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL).returncode == 0

def sign(a):
    key = private_key_path(a.key)
    if not os.path.isfile(key):
        sys.exit("No key at %s. Run `tools/sign-projects.py keygen` first." % key)
    if not built_in_key():
        sys.exit("The app has no public key yet (%s)." % os.path.relpath(PUB, ROOT))
    with open(LIST, "rb") as x, open(COPY, "rb") as y:
        if x.read() != y.read():
            sys.exit("docs/projects.json and the copy inside the app differ. Run `tools/add-project.py --sync` first.")
    signature = openssl("dgst", "-sha256", "-sign", key, LIST, stdout=subprocess.PIPE).stdout
    if not check(signature):
        sys.exit("This private key does not belong to the public key in the app. Nothing was written.")
    with open(SIG, "w", encoding="ascii") as f:
        f.write(base64.b64encode(signature).decode() + "\n")
    print("wrote %s: commit and push it together with docs/projects.json" % os.path.relpath(SIG, ROOT))

def verify(a):
    if not built_in_key():
        sys.exit("The app has no public key yet: it uses only the list that ships inside it.")
    try:
        with open(SIG, encoding="ascii") as f: signature = base64.b64decode(f.read())
    except FileNotFoundError:
        sys.exit("docs/projects.json.sig is missing. Run `tools/sign-projects.py sign`.")
    if not check(signature):
        sys.exit("The signature does NOT match docs/projects.json. Run `tools/sign-projects.py sign`.")
    print("the signature matches")

def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("command", choices=["keygen", "sign", "verify"])
    ap.add_argument("--key", default=DEFAULT_KEY, help="the private key file (default %(default)s)")
    ap.add_argument("--replace", action="store_true", help="keygen: replace the public key already in the app")
    a = ap.parse_args()
    {"keygen": keygen, "sign": sign, "verify": verify}[a.command](a)

if __name__ == "__main__":
    main()
