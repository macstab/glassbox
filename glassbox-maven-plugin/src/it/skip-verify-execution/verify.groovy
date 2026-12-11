def log = new File(basedir, 'build.log').text
assert log.contains('its verify goal is bound to phase none or skipped on every execution')
assert log.contains('-Dglassbox.failOnLeak=false')
assert log.contains('[GB0602]')
// Run 2: the verify execution's own <skip>${skipLeaks}</skip> still applies; glassbox:verify
// itself skips.
assert log.contains('GlassBox is skipped')
// Run 3: -DskipLeaks=false resolves the same expression the other way; verify actually runs.
assert log.contains('GlassBox: verified')
true
