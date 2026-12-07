package com.n3h4a.recon.engine;

/** Tolerances that a reconciliation team would agree with its controllers. All amounts in minor units. */
public final class ReconConfig {

    /** How many business days apart the statement and ledger value dates may be and still match. */
    public int dateWindowDays = 2;
    /** Largest amount difference accepted as deducted bank charges on an otherwise matching payment. */
    public long chargeTolerance = 5_000; // 50.00 in a 2-decimal currency
    /** Reference similarity (0-1) needed to treat two references as the same with a typo. */
    public double fuzzyThreshold = 0.8;
    /** Most entries one side may be split into (bulk settlements). */
    public int maxSplit = 4;
    /** Ledger items valued this many business days before the statement date or later are still "in transit". */
    public int timingDays = 1;
    /** Breaks older than this many business days are escalated to HIGH. */
    public int agedDays = 5;
    /** Breaks at or above this absolute amount are HIGH whatever their age. */
    public long highValue = 100_000_000; // 1,000,000.00

    public static ReconConfig defaults() {
        return new ReconConfig();
    }
}
