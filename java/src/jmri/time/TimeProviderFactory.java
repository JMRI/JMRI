package jmri.time;

import java.util.Map;
import java.util.Set;

import jmri.Category;

/**
 * Factory interface for time providers.
 *
 * @author Daniel Bergqvist (C) 2026
 */
public interface TimeProviderFactory {

    /**
     * Init the factory, for example create categories.
     */
    default void init() {}

    /**
     * Get a set of classes that implements the TimeProvider interface.
     *
     * @return a set of entries with category and class
     */
    Set<Map.Entry<Category, Class<? extends TimeProvider>>> getClasses();

}
