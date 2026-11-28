package com.donutsforlife11.zombiesurvival;

// pure balance math, shared by all pressure systems and executable checks
final class SurvivalBalance {
    private SurvivalBalance() {
    }

    static double clamp(double v, double min, double max) {
        return Double.isFinite(v) ? Math.max(min, Math.min(max, v)) : min;
    }

    static double strength(double difficulty) {
        return .55 + clamp(difficulty, 0, 1) * .9;
    }

    static double age(int day, double difficulty) {
        return 1 + Math.max(0, day - 1) * (.65 + .7 * difficulty);
    }

    static double budget(int day, int players, double difficulty, double base, double growth, double scaling) {
        // linear pressure; avoid exponential growth or an endless-mode numerical overflow
        return (base + Math.max(0, age(day, difficulty) - 1) * growth) * (1 + Math.max(0, players - 1) * scaling) * strength(difficulty);
    }

    static double breakSeconds(double hardness, double multiplier, double min, double max) {
        return clamp(Math.max(0, hardness) * multiplier, min, max);
    }

    static double groupSpeed(double toolSpeedSum, double exponent) {
        return Math.pow(Math.max(1, toolSpeedSum), clamp(exponent, 0, 1));
    }
}
