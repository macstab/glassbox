def log = new File(basedir, 'build.log').text
assert !log.contains('leak check bound to after:package')
def jar = log.indexOf('jar:3.5.1:jar (')
def verifyAt = log.indexOf(':verify (', jar)
def installAt = log.indexOf('install:3.2.0:install (')
assert jar >= 0 && verifyAt > jar && installAt > verifyAt : "jar $jar verify $verifyAt install $installAt"
assert log.contains('GlassBox: verified 2 archive(s)')
true
