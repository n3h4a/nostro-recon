package com.n3h4a.recon.model;

/**
 * Direction of an entry. The correspondent's statement and our own ledger describe the same money from
 * opposite sides: when the correspondent credits our nostro account (money in), we debit the nostro account
 * in our books, because for us it is an asset that has grown. So a statement CREDIT pairs with a ledger DEBIT.
 */
public enum Side {
    CREDIT,
    DEBIT;

    /** The side the same movement has in the other party's books. */
    public Side mirror() {
        return this == CREDIT ? DEBIT : CREDIT;
    }
}
