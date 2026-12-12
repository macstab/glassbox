import java.util.zip.ZipFile

def log = new File(basedir, 'build.log').text
assert log.contains('Tests run: 4, Failures: 0, Errors: 0, Skipped: 0')
// Exactly the two declarations of the test sources, opening 6 elements in one dependency copy.
assert log.contains('2 @GlassBoxFor declaration(s), 6 element(s) opened in 1 dependency copies')
assert !log.contains('1 @GlassBoxFor declaration(s)')

// The sdk jar is the compiler output, unchanged.
def classes = new File(basedir, 'sdk/target/classes')
def jar = new ZipFile(new File(basedir, 'sdk/target/sdk-1.0.0.jar'))
jar.entries().each { entry ->
    if (entry.name.endsWith('.class')) {
        assert jar.getInputStream(entry).bytes == new File(classes, entry.name).bytes : entry.name
    }
}
// The opened copy lives below the app's build directory only.
def report = new File(basedir, 'app/target/glassbox/libraries.json').text
assert report.contains('com.acme.sdk.Client.reset()')
assert report.contains('@GlassBoxFor in com.acme.app.ClientTest')
assert new File(basedir, 'app/target/glassbox/access/opened-test.json').text.contains('"testClass": "com.acme.app.ClientTest"')

// What OpenedCopies checks before it swaps a library copy in: the test sources the declarations
// were scanned from (any test file can gain a @GlassBoxFor), the originals the copies were made from.
def record = new File(basedir, 'app/target/glassbox/libraries/test.fingerprint').text
assert record.contains('format=4')
assert record.contains('root=src/test/java')
def testSource = new File(basedir, 'app/src/test/java/com/acme/app/ClientTest.java')
def sha256 = java.security.MessageDigest.getInstance('SHA-256').digest(testSource.bytes).encodeHex().toString()
assert record.contains("file=src/test/java/com/acme/app/ClientTest.java\t${testSource.length()}\t${sha256}")
assert record.readLines().any { it.startsWith('artifact=') && it.contains('sdk') }
// Only the file that declares @GlassBoxFor can make the copies stale by being edited.
assert record.readLines().contains('library-format=2')
assert record.readLines().contains('declares=src/test/java/com/acme/app/ClientTest.java')
true
