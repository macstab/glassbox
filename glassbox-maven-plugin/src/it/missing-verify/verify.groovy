def log = new File(basedir, 'build.log').text
assert log.contains('its verify goal is not bound to any phase')
assert log.contains('-Dglassbox.failOnLeak=false')
assert log.contains('[GB0602]')
true
