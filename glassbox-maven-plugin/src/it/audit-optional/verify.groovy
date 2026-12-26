// The same sources without requiredAudit: the audit stays optional.
def log = new File(basedir, 'build.log').text
assert !log.contains('GB0108')
assert log.contains('BUILD SUCCESS')
true
