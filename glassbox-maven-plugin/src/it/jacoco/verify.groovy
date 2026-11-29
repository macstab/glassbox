// Line coverage with GlassBox must be identical to the same build without GlassBox.
def row = { File csv ->
    def line = csv.readLines().find { it.contains(',com.acme.shop,PriceCalculator,') }
    assert line : "PriceCalculator missing in ${csv}"
    def cells = line.split(',')
    // GROUP,PACKAGE,CLASS,INSTRUCTION_MISSED,INSTRUCTION_COVERED,BRANCH_MISSED,BRANCH_COVERED,LINE_MISSED,LINE_COVERED,...
    [cells[7] as int, cells[8] as int]
}
def plain = row(new File(basedir, 'target/jacoco-plain/jacoco.csv'))
def glassbox = row(new File(basedir, 'target/site/jacoco/jacoco.csv'))
assert glassbox == plain : "with GlassBox ${glassbox}, without ${plain}"
assert glassbox[1] > 0 : 'no line covered'
true
