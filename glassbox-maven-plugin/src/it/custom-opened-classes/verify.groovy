def log = new File(basedir, 'build.log').text
assert log.contains('Tests run: 1, Failures: 0, Errors: 0, Skipped: 0')

def opened = new File(basedir, 'target/custom-opened/com/acme/shop/PriceCalculator.class')
assert opened.isFile()

// The marker OpenedCopies reads: relative to the project directory, since it is below it, so the
// build cache (and a relocated checkout) stay unaffected.
def marker = new File(basedir, 'target/glassbox/opened-classes.location')
assert marker.text.trim() == 'target/custom-opened'
true
