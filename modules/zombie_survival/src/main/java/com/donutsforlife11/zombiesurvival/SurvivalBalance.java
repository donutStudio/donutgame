package com.donutsforlife11.zombiesurvival;

// pure balance math, shared by all pressure systems and executable checks
final class SurvivalBalance {
    private SurvivalBalance() {
    }

    static double clamp(double v, double min, double max) {
        return Double.isFinite(v) ? Math.max(min, Math.min(max, v)) : min;
    }

    static double strength(double difficulty) {
        return .15 + 1.30 * Math.pow(clamp(difficulty, 0, 1), 1.35);
    }

    static double age(int day, double difficulty) {
        return 1 + Math.max(0, day - 1) * (.20 + 1.15 * Math.pow(clamp(difficulty, 0, 1), 1.2));
    }

    static double obstructionGrace(double difficulty) {
        return 1 + 3 * (1 - clamp(difficulty, 0, 1));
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
