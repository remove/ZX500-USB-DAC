package com.zx.dac;

// Run with assertions enabled. No Android runtime required.
public class ChargeStepsTest {
    public static void main(String[] args) {
        String[] expected = {"50 45", "60 55", "70 65", "80 75", "90 85", "off"};
        assert ChargeSteps.LAST == expected.length - 1;
        for (int i = 0; i < expected.length; i++) {
            int upper = 50 + 10 * i;
            assert ChargeSteps.percent(i) == upper;
            assert ChargeSteps.index(upper == 100 ? 0 : upper) == i;
            assert ChargeSteps.arguments(i, 0).equals(expected[i]);
            assert ChargeSteps.arguments(i, 90).equals(expected[i]);
        }
        assert ChargeSteps.index(95) == 4;
        assert ChargeSteps.index(73) == 2;
        assert ChargeSteps.arguments(2, 40).equals("70 40");
        assert ChargeSteps.arguments(5, 65).equals("off");
        System.out.println("Charge steps: six levels, custom resume and legacy settings PASS");
    }
}
