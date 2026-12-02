def log = new File(basedir, 'build.log').text
// glassbox-core and glassbox-rules (transitive) are refused; the annotation (provided) is fine.
assert log.contains('[GB0212]')
assert log.contains('glassbox-core is on the runtime classpath of the main code')
assert log.contains('glassbox-rules is on the runtime classpath of the main code')
assert !log.contains('glassbox-annotation is on the runtime classpath')
true
