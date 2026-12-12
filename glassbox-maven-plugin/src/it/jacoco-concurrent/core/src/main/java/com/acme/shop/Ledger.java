package com.acme.shop;

public class Ledger {
  private int balance;

  private void book(int amount) {
    if (amount < 0) {
      throw new IllegalArgumentException("negative");
    }
    balance += amount;
  }

  public int balance() {
    return balance;
  }
}
