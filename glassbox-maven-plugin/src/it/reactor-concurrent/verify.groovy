def log = new File(basedir, 'build.log').text
assert log.contains('Using the BuildPlanExecutor implementation')
// The isolation test of b ran while Surefire of a ran on the opened classes, and passed.
assert log =~ /Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: [0-9.]+ s -- in com.acme.b.IsolationTest/
assert log =~ /Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: [0-9.]+ s -- in com.acme.shop.PriceCalculatorTest/
true
