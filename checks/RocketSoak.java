package com.snowrun.mobile;

import static com.snowrun.mobile.RunEngine.*;

import java.awt.image.BufferedImage;
import java.io.File;

import javax.imageio.ImageIO;

/**
 * Optional developer stress run. Reuses fixtures, as the live frame buffer does. All memory figures
 * are for the host JVM and exclude Android native graphics.
 */
public final class RocketSoak {
    private static long heap() {
        Runtime runtime = Runtime.getRuntime();
        return runtime.totalMemory() - runtime.freeMemory();
    }

    public static void main(String[] args) throws Exception {
        String[] scenes = {
            "menu",
            "loading",
            "countdown",
            "day",
            "five",
            "night",
            "eight",
            "cloud",
            "twelve",
            "confirm",
            "finish",
            "reward"
        };
        int[][] pixel = new int[scenes.length][];
        for (int i = 0; i < scenes.length; i++) {
            BufferedImage image =
                    ImageIO.read(new File("checks/fixtures/rocket/" + scenes[i] + ".png"));
            pixel[i] = image.getRGB(0, 0, WIDTH, HEIGHT, null, 0, WIDTH);
        }
        RocketVision vision = new RocketVision(RunEngineChecks::asset, 100);
        int reads = 0;
        long peak = 0, start = System.nanoTime();
        System.out.println("observations,elapsed_ms,post_gc_heap_bytes,peak_sampled_heap_bytes");
        for (int round = 1; round <= 200; round++) {
            for (int i = 0; i < pixel.length; i++) {
                RocketVision.View view = vision.read(pixel[i], 1);
                boolean expectMax = scenes[i].equals("twelve") || scenes[i].equals("night");
                if (view.maximum() != expectMax || view.menu != scenes[i].equals("menu"))
                    throw new AssertionError(scenes[i]);
                reads++;
                peak = Math.max(peak, heap());
            }
            if (round % 25 == 0) {
                System.gc();
                System.out.printf(
                        "%d,%d,%d,%d%n",
                        reads, (System.nanoTime() - start) / 1000000, heap(), peak);
            }
        }
    }
}
