package com.soulreturn.print;

import java.util.List;

public final class SignPassTest {
    public static void main(String[] args) {
        var pass = new SignPass<String>();
        check(pass.body(List.of("wall", "stone", "standing", "planks"), s -> s.equals("wall") || s.equals("standing"))
                .equals(List.of("stone", "planks")));
        check(pass.take().equals(List.of("wall", "standing")));
        check(pass.take().isEmpty());
        check(pass.body(List.of("wall"), s -> true).isEmpty());
        check(pass.take().equals(List.of("wall")));
        pass.sent(100, 5);
        check(!pass.consume(200, 6));
        check(pass.consume(100, 7) && !pass.consume(100, 7));
        pass.sent(101, 10);
        check(!pass.consume(101, 71));
        pass.sent(102, 15);
        pass.sent(103, 76);
        check(!pass.consume(102, 76));
        pass.clear();
        check(!pass.consume(103, 77));
        System.out.println("SignPassTest OK");
    }

    private static void check(boolean ok) {
        if (!ok) {
            throw new AssertionError();
        }
    }
}
