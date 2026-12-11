package com.acme.inventory.internal;

import com.macstab.glassbox.GlassBox;
import java.util.HashMap;
import java.util.Map;

/** Stock levels; not exported from the module. */
public final class Stock {

  @GlassBox("tests read the stock levels")
  private final Map<String, Integer> levels = new HashMap<>();

  /** Creates an empty stock. */
  public Stock() {}

  /**
   * Adds items.
   *
   * @param sku the article
   * @param quantity the quantity
   */
  public void add(String sku, int quantity) {
    levels.merge(sku, quantity, Integer::sum);
  }

  /**
   * Returns the stock level.
   *
   * @param sku the article
   * @return the number of items
   */
  public int count(String sku) {
    return levels.getOrDefault(sku, 0);
  }
}
