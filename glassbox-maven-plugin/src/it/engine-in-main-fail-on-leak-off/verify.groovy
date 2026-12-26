def log = new File(basedir, 'build.log').text
assert log.contains('[GB0212]')
assert log.contains('glassbox-core is on the runtime classpath of the main code')
// failOnLeak = false is still announced (GB0602), but GB0212 is not a leak: its own header.
assert log.contains('[GB0602]')
assert log.contains("GlassBox: GlassBox's test API or engine is in the main code:")
assert !log.contains('opened classes leaked into produced artifacts')
assert log.contains('BUILD FAILURE')
true
