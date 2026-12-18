// Every JaCoCo report reads the compiler output: the coverage recorded on the opened classes,
// translated to the original class ids, shows up in the module reports and the aggregate alike.
def log = new File(basedir, 'build.log').text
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
// Surefire (jacoco.exec) and Failsafe (jacoco-it.exec) of the module itself.
assert lines('core/target/site/jacoco/jacoco.csv', 'PriceCalculator')[1] > 0
assert lines('core/target/site/jacoco-it/jacoco.csv', 'PriceCalculator')[1] > 0
// The aggregate: core's own tests, and app's tests of a core class opened with @GlassBoxFor in a
// copy of the core jar.
def aggregate = 'report/target/site/jacoco-aggregate/jacoco.csv'
assert lines(aggregate, 'PriceCalculator')[1] > 0
def ledger = lines(aggregate, 'Ledger')
assert ledger[1] > 0 : "Ledger (missed, covered lines): ${ledger}"
true
