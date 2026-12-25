def log = new File(basedir, 'build.log').text
assert log.contains('BUILD SUCCESS')
assert !log.contains('GlassBox: skipped for')
// The fingerprint execution the extension adds takes the execution's skip = false, so it runs too.
assert !log.contains('GlassBox: skipped (glassbox.skip)')
assert !log.contains('Add <extensions>true</extensions>')
assert log.contains('Tests run: 5, Failures: 0, Errors: 0, Skipped: 0')
assert log.contains('GlassBox: verified 2 archive(s)')
assert new File(basedir, 'target/glassbox-classes/com/acme/shop/PriceCalculator.class').isFile()
true
