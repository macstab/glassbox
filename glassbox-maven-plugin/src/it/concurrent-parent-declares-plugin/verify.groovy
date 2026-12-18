def log = new File(basedir, 'build.log').text
assert log.contains('Using the BuildPlanExecutor implementation')
assert log.contains('BUILD SUCCESS')
assert !log.contains('has no file')
assert !log.contains('allowConcurrentBuilder')
assert log =~ /Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: [0-9.]+ s -- in com.acme.lib.PricesTest/
assert log =~ /Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: [0-9.]+ s -- in com.acme.tests.PlainTest/
true
