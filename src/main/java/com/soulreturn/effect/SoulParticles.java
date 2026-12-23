package com.soulreturn.effect;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.util.RandomSource;

public final class SoulParticles {
    private SoulParticles() {
    }

    public static void emit(ClientLevel level, RandomSource random, double x, double y, double z,
                            double lastX, double lastY, double lastZ) {
        double centerY = y + 1.0;
        double lastCenterY = lastY + 1.0;
        double dx = x - lastX;
        double dy = centerY - lastCenterY;
        double dz = z - lastZ;
        double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (distance > 0.6) {
            int steps = Math.min(64, (int) Math.ceil(distance / 0.3));
            for (int i = 1; i < steps; i++) {
                double t = i / (double) steps;
                double px = lastX + dx * t + (random.nextDouble() - 0.5) * 0.3;
                double py = lastCenterY + dy * t + (random.nextDouble() - 0.5) * 0.3;
                double pz = lastZ + dz * t + (random.nextDouble() - 0.5) * 0.3;
                level.addParticle(ParticleTypes.PORTAL, px, py, pz,
                        (random.nextDouble() - 0.5) * 0.04,
                        (random.nextDouble() - 0.5) * 0.04,
                        (random.nextDouble() - 0.5) * 0.04);
            }
        }
        for (int i = 0; i < 56; i++) {
            double ux;
            double uy;
            double uz;
            double length;
            do {
                ux = random.nextDouble() * 2.0 - 1.0;
                uy = random.nextDouble() * 2.0 - 1.0;
                uz = random.nextDouble() * 2.0 - 1.0;
                length = Math.sqrt(ux * ux + uy * uy + uz * uz);
            } while (length < 1.0E-4);
            double radius = i < 36
                    ? 0.34 + random.nextDouble() * 0.34
                    : 0.08 + random.nextDouble() * 0.22;
            double px = x + ux / length * radius;
            double py = centerY + uy / length * radius;
            double pz = z + uz / length * radius;
            level.addParticle(ParticleTypes.PORTAL, px, py, pz,
                    (random.nextDouble() - 0.5) * 0.025,
                    (random.nextDouble() - 0.5) * 0.025,
                    (random.nextDouble() - 0.5) * 0.025);
        }
    }
}
