def log = new File(basedir, 'build.log').text
def sources = new File(basedir, 'src/main/java/com/acme/shop').absolutePath
assert log.contains(sources + '/PriceCalculator.java:16: [GB0301] com.acme.shop.PriceCalculator.applyDiscount(java.math.BigDecimal)')
assert log.contains('com.acme.shop.SpecialCalculator declares the same method (' + sources + '/SpecialCalculator.java:6)')
true
