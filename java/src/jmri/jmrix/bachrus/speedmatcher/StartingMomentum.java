package jmri.jmrix.bachrus.speedmatcher;

/**
 * The momentum CVs a locomotive had before speed matching, to be put back
 * afterwards.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.3
 */
public final class StartingMomentum {

    private final int acceleration;
    private final int deceleration;

    /**
     * @param acceleration CV 3, 0 to 255
     * @param deceleration CV 4, 0 to 255
     */
    public StartingMomentum(int acceleration, int deceleration) {
        if (acceleration < 0 || acceleration > 255 || deceleration < 0 || deceleration > 255) {
            throw new IllegalArgumentException("CV 3 " + acceleration + ", CV 4 " + deceleration);
        }
        this.acceleration = acceleration;
        this.deceleration = deceleration;
    }

    /**
     * @return the value of CV 3
     */
    public int getAcceleration() {
        return acceleration;
    }

    /**
     * @return the value of CV 4
     */
    public int getDeceleration() {
        return deceleration;
    }
}
