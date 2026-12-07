package com.n3h4a.recon.engine;

/** How a match was made, in the order the passes run. Earlier passes are stricter and run first. */
public enum MatchRule {
    EXACT_REFERENCE("Same reference, amount and direction"),
    FUZZY_REFERENCE("Same amount and direction; reference differs by a typo"),
    CHARGES_DEDUCTED("Same reference; amount differs by bank charges"),
    AMOUNT_AND_DATE("Same amount and direction within the date window; reference missing or different"),
    SPLIT_SETTLEMENT("One entry on one side equals several entries on the other");

    public final String description;

    MatchRule(String description) {
        this.description = description;
    }
}
