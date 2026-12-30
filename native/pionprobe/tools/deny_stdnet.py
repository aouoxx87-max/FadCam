"""Compile-time overlay ONLY for pinned Pion stdnet. Never modify module cache.
The probe must never construct the fallback Net. Removing its enumerator also removes
anet's private net.zoneCache dependency; do not relax the Go linker check.
"""
import hashlib, pathlib, shutil, sys
source, output = map(pathlib.Path, sys.argv[1:])
original = source.read_bytes()
if hashlib.sha256(original).hexdigest() != '827420909cb20f33155ed88d4dcdb2617d2dc3cba248c8d84c39709b5af73d09':
    sys.exit('Unknown stdnet source; review before changing the pin')
text = original.decode().replace('\n\t"github.com/wlynxg/anet"', '')
a = text.index('func NewNet()'); b = text.index('\n}', a) + 2
text = text[:a] + 'func NewNet() (*Net, error) { return nil, fmt.Errorf("default network disabled in confined probe") }' + text[b:]
a = text.index('func (n *Net) UpdateInterfaces()'); b = text.index('\n}', a) + 2
text = text[:a] + 'func (n *Net) UpdateInterfaces() error { return fmt.Errorf("default enumeration disabled in confined probe") }' + text[b:]
target = output / "transport"
shutil.copytree(source.parent.parent, target)
patched=target / "stdnet" / "net.go"
patched.chmod(0o600); patched.write_text(text)
