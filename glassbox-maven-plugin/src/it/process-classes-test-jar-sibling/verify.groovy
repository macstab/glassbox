def log = new File(basedir, 'build.log').text
assert log.contains('BUILD SUCCESS')
assert new File(basedir, 'b/target/glassbox-classes/com/acme/B.class').isFile()
true
