package com.marianciuc.nexifly.analytics.forecast.domain;

/** Demand class with the two numbers it comes from. */
public record Classification(DemandClass demandClass, double adi, double cv2) {
}
