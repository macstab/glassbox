def log = new File(basedir, 'build.log').text
def sources = new File(basedir, 'src/main/java/com/acme/shop')
assert log.contains(new File(sources, 'PriceCalculator.java').absolutePath + ':16: [GB0301] com.acme.shop.PriceCalculator.applyDiscount(java.math.BigDecimal)')
assert log.contains('com.acme.shop.SpecialCalculator declares the same method (' + new File(sources, 'SpecialCalculator.java').absolutePath + ':6)')
true
