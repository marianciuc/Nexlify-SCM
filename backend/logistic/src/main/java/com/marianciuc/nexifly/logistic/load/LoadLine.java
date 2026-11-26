package com.marianciuc.nexifly.logistic.load;

import java.util.List;

/** One order line to load, with the packaging levels of its product (empty = default profile). */
public record LoadLine(String productKey, int qty, List<PackagingLevel> packaging) {
}
