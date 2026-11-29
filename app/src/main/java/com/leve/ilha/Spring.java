package com.leve.ilha;

import android.view.animation.Interpolator;

/** Mola amortecida de verdade: passa um pouco do alvo e assenta (sem bibliotecas). */
final class Spring implements Interpolator {
    private final double zeta, w0, seconds, wd;

    Spring(double zeta, double hz, double seconds) {
        this.zeta = zeta;
        this.w0 = 2 * Math.PI * hz;
        this.seconds = seconds;
        this.wd = this.w0 * Math.sqrt(1 - zeta * zeta);
    }

    @Override public float getInterpolation(float t) {
        if (t >= 1f) return 1f;
        double tau = t * seconds;
        double e = Math.exp(-zeta * w0 * tau);
        return (float) (1 - e * (Math.cos(wd * tau) + (zeta * w0 / wd) * Math.sin(wd * tau)));
    }
}
