def log = new File(basedir, 'build.log').text
assert log.contains('[GB0212] com.macstab.glassbox.api.GlassBoxFor: is GlassBox\'s test API')
assert log.contains('Shop.java')
// Not allowed: the policy the IDEs read keeps GB0212 as the error it is.
assert !(new File(basedir, 'target/glassbox/policy.json').text =~ /"GB0212"/)
true
