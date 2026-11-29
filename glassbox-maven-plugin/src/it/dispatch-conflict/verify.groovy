def log = new File(basedir, 'build.log').text
assert log.contains('[GB0301] com.acme.shop.PriceCalculator.applyDiscount(java.math.BigDecimal)')
assert log.contains('com.acme.shop.SpecialCalculator declares the same method')
true
