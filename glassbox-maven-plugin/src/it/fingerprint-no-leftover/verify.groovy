import java.security.MessageDigest
import java.util.HexFormat

def log = new File(basedir, 'build.log').text
// fingerprint ran only in run 1; run 2 proves transform does not reuse what it left behind.
assert log.count(':fingerprint (') == 1

def calc = new File(basedir, 'src/main/java/com/acme/shop/Calc.java')
def currentHash = HexFormat.of().formatHex(MessageDigest.getInstance('SHA-256').digest(calc.bytes))

def marker = new File(basedir, 'target/glassbox/opened-classes.location').text
def entry = marker.readLines().find { it.startsWith('file=src/main/java/com/acme/shop/Calc.java') }
assert entry != null
// Run 2 swapped Calc.java's content and never ran glassbox:fingerprint again: before the fix,
// transform fell back to a leftover snapshot file from run 1 and recorded the old content. The
// marker must reflect this build's actual source instead.
assert entry.contains(currentHash)
true
