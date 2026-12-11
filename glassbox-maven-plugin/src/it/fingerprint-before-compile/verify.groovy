def lines = new File(basedir, 'build.log').readLines()
int fingerprintIndex = lines.findIndexOf { it.contains(':fingerprint (') }
int compileIndex = lines.findIndexOf { it.contains(':compile (') }
int transformIndex = lines.findIndexOf { it.contains(':transform (') }
assert fingerprintIndex >= 0
assert compileIndex >= 0
assert transformIndex >= 0
// The goal order the fix relies on: fingerprint snapshots the sources before compile reads them,
// transform (after compile) only ever writes that snapshot into the marker, never one recomputed
// after the fact.
assert fingerprintIndex < compileIndex
assert compileIndex < transformIndex

def snapshot = new File(basedir, 'target/glassbox/source-fingerprint').text
def marker = new File(basedir, 'target/glassbox/opened-classes.location').text
assert marker.contains('format=4')
assert marker.contains('root=src/main/java')
assert marker.contains('file=src/main/java/com/acme/shop/Calc.java')
// Everything but the first line (the marker's own location, absent from the standalone snapshot)
// is the fingerprint: identical because transform wrote the snapshot unchanged, not one it
// recomputed itself after compilation already ran.
assert marker.readLines().drop(1) == snapshot.readLines().drop(1)
true
