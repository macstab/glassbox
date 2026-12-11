def lines = new File(basedir, 'build.log').readLines()
int fingerprintIndex = lines.findIndexOf { it.contains(':fingerprint (') }
int compileIndex = lines.findIndexOf { it.contains(':compile (') }
int transformIndex = lines.findIndexOf { it.contains(':transform (') }
// The POM never lists the fingerprint goal: before the fix it never ran at all, so this index
// stayed -1.
assert fingerprintIndex >= 0
assert compileIndex >= 0
assert transformIndex >= 0
assert fingerprintIndex < compileIndex
assert compileIndex < transformIndex

def log = new File(basedir, 'build.log').text
// fingerprint ran (and so handed its snapshot to transform in memory): the late-root fallback,
// the only other place that log line comes from, never fires.
assert !log.contains('fingerprinting every root at transform time')

def marker = new File(basedir, 'target/glassbox/opened-classes.location').text
assert marker.contains('format=4')
assert marker.contains('root=src/main/java')
assert marker.contains('file=src/main/java/com/acme/shop/Calc.java')
true
