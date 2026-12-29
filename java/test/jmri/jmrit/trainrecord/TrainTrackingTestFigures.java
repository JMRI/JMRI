package jmri.jmrit.trainrecord;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.Objects;

import javax.annotation.Nonnull;

import jmri.Block;
import jmri.util.ThreadingUtil;

/**
 * Figures given to train tracking's measurements for a test, as if trains
 * had run.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public final class TrainTrackingTestFigures {

    private TrainTrackingTestFigures() {
        // class methods only
    }

    /**
     * A boundary measured often enough to be relied on, each time the same.
     *
     * @param measurements train tracking's measurements
     * @param behind       the Block that went empty
     * @param ahead        the Block the trains went on into
     * @param seconds      how much later the Block behind went empty than the
     *                     trains' passing explained, without its sensor's
     *                     debounce
     */
    public static void boundary(@Nonnull TrainTrackingMeasurements measurements, @Nonnull Block behind,
            @Nonnull Block ahead, double seconds) {
        int n = TrainTrackingMeasurements.BOUNDARY_MIN;
        ObjectNode root = JsonNodeFactory.instance.objectNode();
        root.put("version", TrainTrackingMeasurements.STORED_VERSION);
        ObjectNode figure = root.putArray("figures").addObject().put("kind", "boundary")
                .put("from", behind.getSystemName()).put("to", ahead.getSystemName())
                .put("count", n).put("sum", n * seconds).put("sumSquares", n * seconds * seconds);
        ObjectNode sensors = figure.putObject("sensors");
        for (Block b : new Block[]{behind, ahead}) {
            sensors.put(b.getSystemName(), Objects.requireNonNull(b.getSensor(), "sensor").getSystemName());
        }
        for (int i = 0; i < n; i++) {
            figure.withArray("recent").add(seconds);
        }
        ThreadingUtil.runOnLayout(() -> measurements.restore(root));
    }
}
