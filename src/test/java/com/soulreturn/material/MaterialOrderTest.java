package com.soulreturn.material;

public final class MaterialOrderTest {
    private static void check(boolean ok) {
        if (!ok) {
            throw new AssertionError();
        }
    }

    public static void main(String[] args) {
        var order = new MaterialOrder<String>();
        order.preview("ice", 0);
        for (int i = 1; i < MaterialOrder.LOOKAHEAD; i++) {
            order.preview("stone", i);
        }
        order.considerTail("stone", false);
        order.considerTail("ice", false);
        check(order.rank("ice", 0, false, true) > order.rank("stone", 0, false, false));
        check(order.rank("ice", 0, false, true) < order.rank("oak", 1, true, true));
        check(order.rank("stone", 0, true, true) < order.rank("oak", 0, false, true));
        check(order.rank("oak", 0, false, true) < order.rank("wool", 0, false, false));
        String[] slots = {null, "stone", "ice", null, null, null, null, null, null};
        check(order.victim(2, i -> slots[i]) == 1);
        slots[8] = "oak";
        check(order.victim(1, i -> slots[i]) == 8);
        check(order.victim(2, i -> null) == -1);
        check(order.victim(8, i -> "oak") == 8);
        String[] personal = {"food", "oak", "ice", null, null, null, null, null, null};
        int[] priority = {2, 1, 0};
        check(order.victim(0, i -> personal[i], i -> priority[i]) == 2);
        personal[2] = null;
        check(order.victim(0, i -> personal[i], i -> priority[i]) == 1);
        personal[1] = null;
        check(order.victim(0, i -> personal[i], i -> priority[i]) == 0);
        System.out.println("MaterialOrderTest OK");
    }
}
