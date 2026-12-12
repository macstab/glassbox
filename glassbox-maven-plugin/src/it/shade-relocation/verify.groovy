import java.util.zip.ZipFile

def log = new File(basedir, 'build.log').text
assert log.contains('GlassBox: verified 1 archive(s)')
assert !log.contains('GB0601')
assert !log.contains('opened classes leaked')
assert !log.contains('must contain the compiler output')

// The shaded jar is the main artifact, and its own class was rewritten to reference the
// relocated package: not byte-identical to the compiler output, yet nothing was widened.
def jar = new ZipFile(new File(basedir, 'target/shop-1.0.0.jar'))
assert jar.getEntry('shaded/lang3/StringUtils.class') != null
def shaded = jar.getInputStream(jar.getEntry('com/acme/shop/PriceCalculator.class')).bytes
def original = new File(basedir, 'target/classes/com/acme/shop/PriceCalculator.class').bytes
assert shaded != original
assert new String(shaded, 'ISO-8859-1').contains('shaded/lang3/StringUtils')
true
