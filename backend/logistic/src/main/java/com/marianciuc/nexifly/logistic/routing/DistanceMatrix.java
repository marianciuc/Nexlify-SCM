package com.marianciuc.nexifly.logistic.routing;

import com.marianciuc.nexifly.logistic.domain.Enums.MatrixSource;

/** Asymmetric road matrix for one profile: metres and seconds, indexed like the input points. */
public record DistanceMatrix(double[][] distanceM, double[][] durationS, MatrixSource source) {

    public int size() {
        return distanceM.length;
    }

    public double km(int from, int to) {
        return distanceM[from][to] / 1000.0;
    }

    public double minutes(int from, int to) {
        return durationS[from][to] / 60.0;
    }
}
