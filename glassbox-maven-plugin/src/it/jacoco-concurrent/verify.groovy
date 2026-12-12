// The coverage recorded on the opened classes is translated to the original class ids under the
// concurrent builder too: both module reports show covered lines, none says "does not match".
def log = new File(basedir, 'build.log').text
assert log.contains('BUILD SUCCESS')
assert !log.contains('does not match') : 'execution data recorded against opened classes'
assert log.contains('GlassBox: translated')

def lines = { String csv, String type ->
    def file = new File(basedir, csv)
    assert file.isFile() : "missing ${csv}"
    def row = file.readLines().find { it.contains(",com.acme.shop,${type},") }
    assert row : "${type} missing in ${csv}"
    def cells = row.split(',')
    // GROUP,PACKAGE,CLASS,INSTRUCTION_MISSED,INSTRUCTION_COVERED,BRANCH_MISSED,BRANCH_COVERED,LINE_MISSED,LINE_COVERED,...
    [cells[7] as int, cells[8] as int]
}
assert lines('core/target/site/jacoco/jacoco.csv', 'PriceCalculator')[1] > 0
// app has no main code, so no report of its own; its tests of a core class opened with
// @GlassBoxFor in a copy of the core jar recorded against the copy, and that is translated too.
assert new File(basedir, 'app/target/jacoco.exec').isFile()
assert log.count('GlassBox: translated') == 2 : 'one translation per module'
true
