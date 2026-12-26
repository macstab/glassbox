def log = new File(basedir, 'build.log').text
assert log.contains('Compiling with eclipse')
assert log.contains('BUILD SUCCESS')
// CalcTest breaks the access rules (GB0202 with javac); ECJ cannot check them, so GlassBox says so.
assert log.contains('[WARNING] GlassBox: ecj compiles with compilerId eclipse, which does not run javac plug-ins') : 'GB0202 dropped silently'
assert log.count('compiles with compilerId eclipse') == 1
true
