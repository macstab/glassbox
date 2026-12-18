import java.security.MessageDigest
import java.util.HexFormat

def sha256 = { File file -> HexFormat.of().formatHex(MessageDigest.getInstance('SHA-256').digest(file.bytes)) }

def log = new File(basedir, 'build.log').text
int fingerprintIndex = log.indexOf(':fingerprint (')
int rewriteIndex = log.indexOf(':copy-resources (rewrite-source)')
assert fingerprintIndex >= 0
// The goal order the IT relies on: the rewrite happens after fingerprint, before compile.
assert rewriteIndex > fingerprintIndex

def source = new File(basedir, 'src/main/java/com/acme/shop/Calc.java')
def original = new File(basedir, 'src/original/Calc.java')
def rewrittenHash = sha256(source)
def originalHash = sha256(original)
// The rewrite really changed the file compile read.
assert rewrittenHash != originalHash

def marker = new File(basedir, 'target/glassbox/opened-classes.location').text
def entry = marker.readLines().find { it.startsWith('file=src/main/java/com/acme/shop/Calc.java') }
assert entry != null
// transform must record the snapshot fingerprint handed over in memory, taken before the rewrite;
// recomputing at transform time (the silent fallback) would record the rewritten content instead.
assert entry.contains(originalHash)
assert !entry.contains(rewrittenHash)
true
