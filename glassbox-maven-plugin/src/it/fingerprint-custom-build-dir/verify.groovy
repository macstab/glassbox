def log = new File(basedir, 'build.log').text
assert !log.contains('was added as a compile source root after glassbox:fingerprint ran')

def marker = new File(basedir, 'out/glassbox/opened-classes.location').text
assert marker.contains('root=src/main/java')
assert !marker.contains('root=out')
assert marker.contains('file=src/main/java/com/acme/shop/Calc.java')
true
