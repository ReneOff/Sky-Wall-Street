package com.skyflip.core;

/** Programme lineaire : le x >= 0 qui rend c.x le plus grand possible avec A.x <= b (b >= 0). */
final class Simplex {
    private Simplex() {}

    private static final int MAX_PIVOTS = 20_000;

    /** a est modifie. null si le calcul n'aboutit pas. */
    static double[] solve(double[][] a, double[] b, double[] c) {
        int m = b.length, n = c.length;
        int[] row = new int[m], col = new int[n];
        double[] rhs = new double[m], z = new double[n];
        java.util.Random rnd = new java.util.Random(1);
        for (int i = 0; i < m; i++) { row[i] = n + i; rhs[i] = b[i] + 1e-7 * (1 + rnd.nextDouble()); }   // un rien en plus : evite de tourner en rond quand b = 0
        for (int j = 0; j < n; j++) { col[j] = j; z[j] = c[j]; }
        for (int it = 0; it < MAX_PIVOTS; it++) {
            int e = -1, l = -1;
            for (int j = 0; j < n; j++) if (z[j] > 1e-7 && (e < 0 || z[j] > z[e])) e = j;
            if (e < 0) {
                double[] x = new double[n];
                for (int i = 0; i < m; i++) if (row[i] < n) x[row[i]] = rhs[i];
                return x;
            }
            for (int i = 0; i < m; i++) if (a[i][e] > 1e-9 && (l < 0 || rhs[i] / a[i][e] < rhs[l] / a[l][e])) l = i;
            if (l < 0) return null;
            double p = a[l][e];
            a[l][e] = 1;
            for (int j = 0; j < n; j++) a[l][j] /= p;
            rhs[l] /= p;
            for (int i = 0; i < m; i++) {
                double f = a[i][e];
                if (i == l || f == 0) continue;
                a[i][e] = 0;
                for (int j = 0; j < n; j++) a[i][j] -= f * a[l][j];
                rhs[i] -= f * rhs[l];
            }
            double f = z[e];
            z[e] = 0;
            for (int j = 0; j < n; j++) z[j] -= f * a[l][j];
            int t = row[l]; row[l] = col[e]; col[e] = t;
        }
        return null;
    }
}
