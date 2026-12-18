def log = new File(basedir, 'build.log').text
assert log.contains('was added as a compile source root after glassbox:fingerprint ran')

def marker = new File(basedir, 'target/glassbox/opened-classes.location').text
// The late root itself, and a file below it, are in the marker transform wrote: an edit to
// src/main/late-gen/com/acme/shop/Extra.java would change this entry, so OpenedCopies would see it
// as stale on the next check, not permanently fresh.
assert marker.contains('root=src/main/late-gen')
assert marker.contains('file=src/main/late-gen/com/acme/shop/Extra.java')
true
