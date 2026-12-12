package com.acme.inventory;

import com.acme.inventory.internal.Stock;
import com.macstab.glassbox.GlassBox;

/** The public inventory API. */
public final class Inventory {

  @GlassBox("tests replace the stock")
  private final Stock stock = new Stock();

  /** Creates an empty inventory. */
  public Inventory() {}

  /**
   * Adds items.
   *
   * @param sku the article
   * @param quantity the quantity
   */
  public void add(String sku, int quantity) {
    stock.add(sku, quantity);
  }

  /**
   * Tells whether an article is available.
   *
   * @param sku the article
   * @return {@code true} if at least one item is in stock
   */
  public boolean available(String sku) {
    return stock.count(sku) > 0;
  }
}
