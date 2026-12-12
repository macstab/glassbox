import java.util.zip.ZipFile

def log = new File(basedir, 'build.log').text
assert log.contains('Tests run: 5, Failures: 0, Errors: 0, Skipped: 0')
assert log.contains('GlassBox: verified 2 archive(s)')
assert !log.contains('leak check bound to after:package')

def classes = new File(basedir, 'target/classes')
def jar = new ZipFile(new File(basedir, 'target/shop-1.0.0.jar'))
int compared = 0
jar.entries().each { entry ->
    if (entry.name.endsWith('.class')) {
        assert jar.getInputStream(entry).bytes == new File(classes, entry.name).bytes : entry.name
        compared++
    }
}
assert compared >= 2

def opened = new File(basedir, 'target/glassbox-classes/com/acme/shop/PriceCalculator.class').bytes
def original = new File(classes, 'com/acme/shop/PriceCalculator.class').bytes
assert opened != original
assert new File(basedir, 'target/glassbox/report.json').text.contains('applyDiscount(java.math.BigDecimal)')

def policy = new File(basedir, 'target/glassbox/policy.json').text
// Relative to the project, so the policy does not depend on where the project is checked out.
assert policy.contains('"src/test/java"')
assert !policy.contains(basedir.absolutePath.replace('\\', '/'))
true
