package io.github.titaniumlock;

public final class PasscodeTest {
    public static void main(String[] args) throws Exception {
        String stored = Passcode.hash("correct horse".toCharArray());
        check(Passcode.matches("correct horse".toCharArray(), stored), "right passcode");
        check(!Passcode.matches("correct Horse".toCharArray(), stored), "wrong passcode");
        check(!Passcode.matches(new char[0], stored), "empty passcode");
        check(!stored.equals(Passcode.hash("correct horse".toCharArray())), "salted");
        for (String bad : new String[] {"", "x", "1:2", "1::", "0:AAAA:AAAA", ":::", "a:b:c"}) {
            check(!Passcode.matches("correct horse".toCharArray(), bad), "damaged: " + bad);
        }
        check(Passcode.isDigits("012389".toCharArray()), "digits");
        check(!Passcode.isDigits("12345a".toCharArray()), "not digits");
        check(Passcode.delayAfter(0) == 0 && Passcode.delayAfter(4) == 0, "free attempts");
        check(Passcode.delayAfter(5) == 30_000, "first delay");
        check(Passcode.delayAfter(6) == 60_000, "doubles");
        check(Passcode.delayAfter(12) == 3_600_000, "capped");
        check(Passcode.delayAfter(Integer.MAX_VALUE) == 3_600_000, "no overflow");
        System.out.println("PasscodeTest passed");
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}
