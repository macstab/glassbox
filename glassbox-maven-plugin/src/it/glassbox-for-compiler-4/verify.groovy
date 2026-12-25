def log = new File(basedir, 'build.log').text
assert log.contains('GlassBox: maven-compiler-plugin 4.0.0-beta-4 compiles the tests of app against the original libraries')
assert log.contains('Use maven-compiler-plugin 3.x')
assert !log.contains('has private access')
true
