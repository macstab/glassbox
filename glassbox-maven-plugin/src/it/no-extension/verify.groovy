def log = new File(basedir, 'build.log').text
assert log.contains('Add <extensions>true</extensions> to the glassbox-maven-plugin declaration')
true
