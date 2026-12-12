def lines = new File(basedir, 'build.log').readLines()
int fingerprintIndex = lines.findIndexOf { it.contains(':fingerprint (') }
int compileIndex = lines.findIndexOf { it.contains(':compile (') }
int transformIndex = lines.findIndexOf { it.contains(':transform (') }
assert fingerprintIndex >= 0
assert compileIndex >= 0
assert transformIndex >= 0
// The goal order the fix relies on: fingerprint snapshots the sources before compile reads them;
// transform (after compile) uses that snapshot, handed to it in memory, not one recomputed after
// the fact. fingerprint-no-leftover proves the "not recomputed" half across separate builds.
assert fingerprintIndex < compileIndex
assert compileIndex < transformIndex
// The POM binds fingerprint itself: the extension must not add a second binding on top of it.
assert new File(basedir, 'build.log').text.count(':fingerprint (') == 1

def marker = new File(basedir, 'target/glassbox/opened-classes.location').text
assert marker.contains('format=4')
assert marker.contains('root=src/main/java')
assert marker.contains('file=src/main/java/com/acme/shop/Calc.java')
true
