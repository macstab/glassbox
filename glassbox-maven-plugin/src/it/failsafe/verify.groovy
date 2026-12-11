import java.util.zip.ZipFile

def log = new File(basedir, 'build.log').text
assert log =~ /--- failsafe:[0-9.]+:integration-test/
assert log.contains('Tests run: 2, Failures: 0, Errors: 0, Skipped: 0')
assert !log.contains('IllegalAccessError')
// The project artifact is the jar again after Failsafe: glassbox:verify checks it, and it holds the
// compiler output unchanged.
assert log.contains('GlassBox: verified 1 archive(s)')
def classes = new File(basedir, 'target/classes')
def jar = new ZipFile(new File(basedir, 'target/shop-1.0.0.jar'))
def entry = jar.getEntry('com/acme/shop/PriceCalculator.class')
assert jar.getInputStream(entry).bytes == new File(classes, entry.name).bytes
true
