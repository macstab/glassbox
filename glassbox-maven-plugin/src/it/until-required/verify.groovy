def log = new File(basedir, 'build.log').text
// The policy requires until, so the javac plugin got the project version (1.0.0) as its own
// argument: only the declaration whose until the version reached is reported, at its annotation.
assert log.contains('PriceCalculator.java:[12,3] [GB0502]')
assert log.contains('expired: until = 1.0.0, project version is 1.0.0')
assert !log.contains('PriceCalculator.java:[7,3] [GB0502]')
assert log.contains('[INFO] 1 error')
// The version is not part of the policy file, which every compilation takes as input.
assert !new File(basedir, 'target/glassbox/policy.json').text.contains('projectVersion')
assert new File(basedir, 'target/glassbox/project.version').text.trim() == '1.0.0'
true
