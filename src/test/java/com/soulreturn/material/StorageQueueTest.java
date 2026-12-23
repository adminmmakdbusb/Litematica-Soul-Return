package com.soulreturn.material;

import static com.soulreturn.material.StorageQueue.Tier.*;

public final class StorageQueueTest {
    public static void main(String[] args) {
        var queue = new StorageQueue<String, String>();
        var remote = new StorageQueue.Pull<>("A", "sb", CURRENT, 1, 200, 0);
        var local = new StorageQueue.Pull<>("B", "tss", NEXT, 2, 300, 0);
        queue.offer(remote);
        queue.offer(local);
        check(queue.next("tss", 1) == remote);
        for (int i = 0; i < StorageQueue.MAX_SKIPS; i++) {
            check(queue.next("tss", 4) == local);
            check(queue.submitted(local));
        }
        check(queue.next("tss", 4) == remote && !queue.submitted(remote));
        var first = new StorageQueue.Pull<>("C", "sb", FIRST, 0, 1, 0);
        queue.offer(first);
        check(queue.next("tss", 4) == first);
        queue.refresh();
        check(queue.next("sb", 4) == null);
        for (int i = 0; i < StorageQueue.WINDOW; i++) {
            queue.offer(new StorageQueue.Pull<>("item" + i, "sb", CURRENT, i, 5, 0));
        }
        queue.offer(local);
        check(queue.next("tss", 36).source().equals("sb"));
        check(!StorageQueue.secondStack(64, 64, 64, 5));
        check(StorageQueue.secondStack(65, 64, 64, 5));
        check(StorageQueue.secondStack(33, 16, 16, 2));
        check(!StorageQueue.secondStack(98, 16, 16, 1));
        check(!StorageQueue.secondStack(129, 128, 64, 5));
        check(!StorageQueue.secondStack(200, 15, 16, 3));
        check(!StorageQueue.secondStack(12, 1, 1, 3));
        System.out.println("StorageQueueTest OK");
    }

    private static void check(boolean ok) {
        if (!ok) {
            throw new AssertionError();
        }
    }
}
