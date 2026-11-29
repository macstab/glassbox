def log = new File(basedir, 'build.log').text
assert log.contains('[GB0212] com.macstab.glassbox.api.GlassBoxFor: is GlassBox\'s test API')
assert log.contains('Shop.java')
true
