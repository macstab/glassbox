def log = new File(basedir, 'build.log').text
// Only the element without @GlassBoxAudit is reported, at its annotation.
assert log.contains('PriceCalculator.java:[8,3] [GB0108]')
assert log.contains('requires audit data: risk; add @GlassBoxAudit(risk = GlassBoxAudit.LOW)')
assert !log.contains('PriceCalculator.java:[12,3] [GB0108]')
assert log.contains('[INFO] 1 error')
true
