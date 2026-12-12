def log = new File(basedir, 'build.log').text
assert log.contains('GlassBox: Maven 4 concurrent builder: leak check bound to after:package')
def jar = log.indexOf('jar:3.5.1:jar (')
def verifyAt = log.indexOf(':verify (', jar)
def installAt = log.indexOf('install:3.2.0:install (')
assert jar >= 0 && verifyAt > jar && installAt > verifyAt : "jar $jar verify $verifyAt install $installAt"
def archives = (log =~ /GlassBox: verified (\d+) archive\(s\)/)
assert archives.find() && (archives.group(1) as int) >= 1
assert log.contains('BUILD SUCCESS')
assert new File(localRepositoryPath, ['com', 'acme', 'c-install-clean', 'shop', '1.0.0', 'shop-1.0.0.jar'].join(File.separator)).isFile()
true
