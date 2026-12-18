def log = new File(basedir, 'build.log').text
// First build: refused with the reason and the way out.
assert log.contains('[ERROR] Failed to execute goal com.macstab.glassbox:glassbox-maven-plugin')
assert log.contains('the artifact of a has no file')
assert log.contains('or set glassbox.allowConcurrentBuilder=true to accept it.')
// Second build: accepted, and still warned about.
assert log.contains('[WARNING] GlassBox: Maven builds this reactor with the concurrent builder')
assert log.contains('accepted by glassbox.allowConcurrentBuilder')
true
