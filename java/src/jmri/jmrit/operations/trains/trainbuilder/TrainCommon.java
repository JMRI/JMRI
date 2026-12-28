package jmri.jmrit.operations.trains.trainbuilder;

import com.fasterxml.jackson.databind.util.StdDateFormat;

import java.awt.*;
import java.io.PrintWriter;
import java.text.MessageFormat;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

import javax.swing.JLabel;

import jmri.InstanceManager;
import jmri.jmrit.operations.locations.*;
import jmri.jmrit.operations.locations.divisions.DivisionManager;
import jmri.jmrit.operations.rollingstock.RollingStock;
import jmri.jmrit.operations.rollingstock.cars.*;
import jmri.jmrit.operations.rollingstock.engines.*;
import jmri.jmrit.operations.routes.RouteLocation;
import jmri.jmrit.operations.setup.Control;
import jmri.jmrit.operations.setup.Setup;
import jmri.jmrit.operations.trains.*;
import jmri.util.ColorUtil;
import jmri.util.davidflanagan.HardcopyWriter;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Common routines for trains
 *
 * @author Daniel Boudreau (C) Copyright 2008, 2009, 2010, 2011, 2012, 2013,
 *         2021, 2025
 */
public class TrainCommon {

    protected String tab = tabString("", Setup.getManifestTabLength()); // NOI18N
    protected static final String NEW_LINE = "\n"; // NOI18N
    public static final String SPACE = " ";
    public static final String BLANK_LINE = " ";
    protected static final char HORIZONTAL_LINE_CHAR = '-';
    protected static final String BUILD_REPORT_CHAR = "-";
    public static final String HYPHEN = "-";
    protected static final char VERTICAL_LINE_CHAR = '|';
    protected static final String TEXT_COLOR_START = "<FONT color=\"";
    protected static final String TEXT_COLOR_DONE = "\">";
    protected static final String TEXT_COLOR_END = "</FONT>";
    protected static final String TEXT_BOLD = "<b>";
    protected static final String TEXT_BOLD_END = "</b>";
    protected static final String TEXT_SIZE_START = "<FONT size=\"";
    protected static final String TEXT_SIZE_DONE = "\">";
    protected static final String TEXT_SIZE_END = "</FONTSIZE>";
    protected static final String TEXT_ITALIC = "<i>";
    protected static final String TEXT_ITALIC_END = "</i>";

    // when true a pick up, when false a set out
    protected static final boolean PICKUP = true;
    // when true Manifest, when false switch list
    protected static final boolean IS_MANIFEST = true;
    // when true local car move
    public static final boolean LOCAL = true;
    // when true engine attribute, when false car
    protected static final boolean ENGINE = true;
    // when true, two column table is sorted by track names
    public static final boolean IS_TWO_COLUMN_TRACK = true;

    protected CarManager carManager = InstanceManager.getDefault(CarManager.class);
    protected EngineManager engineManager = InstanceManager.getDefault(EngineManager.class);
    protected LocationManager locationManager = InstanceManager.getDefault(LocationManager.class);
    
    protected int _order;

    // for switch lists
    protected boolean _pickupCars; // true when there are pickups
    protected boolean _dropCars; // true when there are set outs

    /**
     * Used to generate "Two Column" format for engines.
     *
     * @param file       Manifest or Switch List File
     * @param engineList List of engines for this train.
     * @param rl         The RouteLocation being printed.
     * @param isManifest True if manifest, false if switch list.
     */
    protected void blockLocosTwoColumn(PrintWriter file, List<Engine> engineList, RouteLocation rl,
            boolean isManifest) {
        if (isThereWorkAtLocation(null, engineList, rl)) {
            printEngineHeader(file, isManifest, !IS_TWO_COLUMN_TRACK);
        }
        int lineLength = getLineLength(isManifest);
        for (Engine engine : engineList) {
            if (engine.getRouteLocation() == rl && !engine.getTrackName().equals(Engine.NONE)) {
                String pullText = padAndTruncate(pickupEngine(engine, !IS_TWO_COLUMN_TRACK).trim(), lineLength / 2);
                pullText = formatColorString(pullText, Setup.getPickupEngineColor());
                String s = pullText + VERTICAL_LINE_CHAR + tabString("", lineLength / 2 - 1);
                addLine(file, s);
            }
            if (engine.getRouteDestination() == rl) {
                String dropText = padAndTruncate(dropEngine(engine, !IS_TWO_COLUMN_TRACK).trim(), lineLength / 2 - 1);
                dropText = formatColorString(dropText, Setup.getDropEngineColor());
                String s = tabString("", lineLength / 2) + VERTICAL_LINE_CHAR + dropText;
                addLine(file, s);
            }
        }
    }

    /**
     * Produces a two column format for engine pick ups and set outs. Sorted by
     * track blocking order. Track name in header format, track name removed
     * from format. This routine is used to generate the "Two Column by Track"
     * format for locomotives.
     *
     * @param file       Manifest or switch list File
     * @param engineList List of engines for this train
     * @param rl         The RouteLocation being printed
     * @param isManifest True if manifest, false if switch list.
     */
    protected void blockLocosByTrackNameTwoColumn(PrintWriter file, List<Engine> engineList, RouteLocation rl,
            boolean isManifest) {
        index = 0;
        List<Track> tracks = rl.getLocation().getTracksByBlockingOrderList(null);
        List<String> trackNames = new ArrayList<>();
        if (isThereWorkAtLocation(null, engineList, rl)) {
            printEngineHeader(file, isManifest, IS_TWO_COLUMN_TRACK);
        }
        int lineLength = getLineLength(isManifest);
        for (Track track : tracks) {
            String trackName = track.getSplitName();
            if (trackNames.contains(trackName)) {
                continue;
            }
            for (Engine engine : engineList) {
                if (engine.getTrack() != null &&
                        engine.getRouteLocation() == rl &&
                        trackName.equals(engine.getSplitTrackName())) {
                    if (!trackNames.contains(trackName)) {
                        printTrackNameHeader(file, trackName, isManifest);
                    }
                    trackNames.add(trackName); // use a track name once
                    String pullText = padAndTruncate(pickupEngine(engine, IS_TWO_COLUMN_TRACK).trim(), lineLength / 2);
                    pullText = formatColorString(pullText, Setup.getPickupEngineColor());
                    String s = pullText + VERTICAL_LINE_CHAR + tabString("", lineLength / 2 - 1);
                    addLine(file, s);
                }
                if (engine.getRouteDestination() == rl &&
                        trackName.equals(engine.getSplitDestinationTrackName())) {
                    if (!trackNames.contains(trackName)) {
                        printTrackNameHeader(file, trackName, isManifest);
                    }
                    trackNames.add(trackName); // use a track name once
                    String dropText =
                            padAndTruncate(dropEngine(engine, IS_TWO_COLUMN_TRACK).trim(), lineLength / 2 - 1);
                    dropText = formatColorString(dropText, Setup.getDropEngineColor());
                    String s = tabString("", lineLength / 2) + VERTICAL_LINE_CHAR + dropText;
                    addLine(file, s);
                }
            }
        }
    }

    /**
     * Adds a list of locomotive pick ups for the route location to the output
     * file. Used to generate "Standard" format.
     *
     * @param file       Manifest or Switch List File
     * @param engineList List of engines for this train.
     * @param rl         The RouteLocation being printed.
     * @param isManifest True if manifest, false if switch list
     */
    protected void pickupEngines(PrintWriter file, List<Engine> engineList, RouteLocation rl, boolean isManifest) {
        boolean printHeader = Setup.isPrintHeadersEnabled();
        for (Engine engine : engineList) {
            if (engine.getRouteLocation() == rl && !engine.getTrackName().equals(Engine.NONE)) {
                if (printHeader) {
                    printPickupEngineHeader(file, isManifest);
                    printHeader = false;
                }
                pickupEngine(file, engine, isManifest);
            }
        }
    }

    private void pickupEngine(PrintWriter file, Engine engine, boolean isManifest) {
        engine.setOrder(++_order + HYPHEN + engine.getRouteDestination().getSequenceNumber());
        StringBuffer buf = new StringBuffer(padAndTruncateIfNeeded(Setup.getPickupEnginePrefix(),
                isManifest ? Setup.getManifestPrefixLength() : Setup.getSwitchListPrefixLength()));
        String[] format = Setup.getPickupEngineMessageFormat();
        for (String attribute : format) {
            String s = getEngineAttribute(engine, attribute, PICKUP);
            if (!checkStringLength(buf.toString() + s, isManifest)) {
                addLine(file, buf, Setup.getPickupEngineColor());
                buf = new StringBuffer(tab); // new line
            }
            buf.append(s);
        }
        addLine(file, buf, Setup.getPickupEngineColor());
    }

    /**
     * Adds a list of locomotive drops for the route location to the output
     * file. Used to generate "Standard" format.
     *
     * @param file       Manifest or Switch List File
     * @param engineList List of engines for this train.
     * @param rl         The RouteLocation being printed.
     * @param isManifest True if manifest, false if switch list
     */
    protected void dropEngines(PrintWriter file, List<Engine> engineList, RouteLocation rl, boolean isManifest) {
        boolean printHeader = Setup.isPrintHeadersEnabled();
        for (Engine engine : engineList) {
            if (engine.getRouteDestination() == rl) {
                if (printHeader) {
                    printDropEngineHeader(file, isManifest);
                    printHeader = false;
                }
                dropEngine(file, engine, isManifest);
            }
        }
    }

    private void dropEngine(PrintWriter file, Engine engine, boolean isManifest) {
        StringBuffer buf = new StringBuffer(padAndTruncateIfNeeded(Setup.getDropEnginePrefix(),
                isManifest ? Setup.getManifestPrefixLength() : Setup.getSwitchListPrefixLength()));
        String[] format = Setup.getDropEngineMessageFormat();
        for (String attribute : format) {
            String s = getEngineAttribute(engine, attribute, !PICKUP);
            if (!checkStringLength(buf.toString() + s, isManifest)) {
                addLine(file, buf, Setup.getDropEngineColor());
                buf = new StringBuffer(tab); // new line
            }
            buf.append(s);
        }
        addLine(file, buf, Setup.getDropEngineColor());
    }

    /**
     * Returns the pick up string for a loco. Useful for frames like the train
     * conductor, yardmaster, and two column format.
     *
     * @param engine           The Engine.
     * @param isTwoColumnTrack when true two column track by name.
     * @return engine pick up string
     */
    public String pickupEngine(Engine engine, boolean isTwoColumnTrack) {
        String[] format = Setup.getPickupEngineMessageFormat();
        if (isTwoColumnTrack) {
            format = Setup.getPickupEngineTwoColumnByTrackMessageFormat();
        }
        StringBuilder builder = new StringBuilder();
        for (String attribute : format) {
            builder.append(getEngineAttribute(engine, attribute, PICKUP));
        }
        return builder.toString();
    }

    /**
     * Returns the drop string for a loco. Useful for frames like the train
     * conductor and yardmaster.
     *
     * @param engine           The Engine.
     * @param isTwoColumnTrack when true two column track by name.
     * @return engine drop string
     */
    public String dropEngine(Engine engine, boolean isTwoColumnTrack) {
        String[] format = Setup.getDropEngineMessageFormat();
        if (isTwoColumnTrack) {
            format = Setup.getDropEngineTwoColumnByTrackMessageFormat();
        }
        StringBuilder builder = new StringBuilder();
        for (String attribute : format) {
            builder.append(getEngineAttribute(engine, attribute, !PICKUP));
        }
        return builder.toString();
    }

    // the next three booleans are used to limit the header to once per location
    boolean _printPickupHeader = true;
    boolean _printSetoutHeader = true;
    boolean _printLocalMoveHeader = true;

    /**
     * Block cars by track, then pick up and set out for each location in a
     * train's route. This routine is used for the "Standard" format.
     *
     * @param file        Manifest or switch list File
     * @param train       The train being printed.
     * @param carList     List of cars for this train
     * @param rl          The RouteLocation being printed
     * @param printHeader True if new location.
     * @param isManifest  True if manifest, false if switch list.
     */
    protected void blockCarsByTrack(PrintWriter file, Train train, List<Car> carList, RouteLocation rl,
            boolean printHeader, boolean isManifest) {
        // when work is grouped, the 2nd of two locations with the same name can't
        // share the headers of the 1st
        if (printHeader || Setup.isSortByTrackNameEnabled() && Setup.isPrintHeadersEnabled()) {
            _printPickupHeader = true;
            _printSetoutHeader = true;
            _printLocalMoveHeader = true;
        }
        List<Track> tracks = new ArrayList<>();
        List<String> trackNames = new ArrayList<>();
        for (Track track : rl.getLocation().getTracksByNameList(null)) {
            if (!trackNames.contains(track.getSplitName())) {
                trackNames.add(track.getSplitName()); // use a track name once
                tracks.add(track);
            }
        }
        if (!Setup.isSortByTrackNameEnabled() && !tracks.isEmpty()) {
            tracks = tracks.subList(0, 1); // one pass, cars aren't filtered by track
        }
        clearUtilityCarTypes(); // list utility cars by quantity

        // Headers are only printed once per location, so when they're enabled
        // each type of work has to stay together and is sorted by track within
        // its block. Without headers, all of the work for a track is together.
        if (Setup.isPrintHeadersEnabled()) {
            for (Track track : tracks) {
                blockCarsPickups(file, train, carList, rl, track, isManifest);
            }
            // local moves first if grouped
            for (Track track : tracks) {
                blockCarsSetoutsAndMoves(file, train, carList, rl, track, isManifest, false,
                        Setup.isGroupCarMovesEnabled());
            }
            // set outs or both
            for (Track track : tracks) {
                blockCarsSetoutsAndMoves(file, train, carList, rl, track, isManifest, true,
                        !Setup.isGroupCarMovesEnabled());
            }
        } else {
            for (Track track : tracks) {
                // car pick ups
                blockCarsPickups(file, train, carList, rl, track, isManifest);

                // now do car set outs and local moves
                // group local moves first?
                blockCarsSetoutsAndMoves(file, train, carList, rl, track, isManifest, false,
                        Setup.isGroupCarMovesEnabled());
                // set outs or both
                blockCarsSetoutsAndMoves(file, train, carList, rl, track, isManifest, true,
                        !Setup.isGroupCarMovesEnabled());
            }
        }
    }

    private void blockCarsPickups(PrintWriter file, Train train, List<Car> carList, RouteLocation rl,
            Track track, boolean isManifest) {
        for (RouteLocation rld : train.getTrainBlockingOrder()) {
            for (Car car : carList) {
                if (Setup.isSortByTrackNameEnabled() &&
                        !track.getSplitName().equals(car.getSplitTrackName())) {
                    continue;
                }
                // Block cars
                // caboose or FRED is placed at end of the train
                // passenger cars are already blocked in the car list
                // passenger cars with negative block numbers are placed at
                // the front of the train, positive numbers at the end of
                // the train.
                if (isNextCar(car, rl, rld)) {
                    // determine if pick up header is needed
                    printPickupCarHeader(file, car, isManifest, !IS_TWO_COLUMN_TRACK);

                    // use truncated format if there's a switch list
                    boolean isTruncate = Setup.isPrintTruncateManifestEnabled() &&
                            rl.getLocation().isSwitchListEnabled();

                    if (car.isUtility()) {
                        pickupUtilityCars(file, carList, car, isTruncate, isManifest);
                    } else if (isManifest && isTruncate) {
                        pickUpCarTruncated(file, car, isManifest);
                    } else {
                        pickUpCar(file, car, isManifest);
                    }
                    _pickupCars = true;
                }
            }
        }
    }

    private void blockCarsSetoutsAndMoves(PrintWriter file, Train train, List<Car> carList, RouteLocation rl,
            Track track, boolean isManifest, boolean isSetout, boolean isLocalMove) {
        for (Car car : carList) {
            if (!car.isLocalMove() && isSetout || car.isLocalMove() && isLocalMove) {
                if (Setup.isSortByTrackNameEnabled() &&
                        car.getRouteLocation() != null &&
                        car.getRouteDestination() == rl) {
                    // must sort local moves by car's destination track name and not car's track name
                    // sorting by car's track name fails if there are "similar" location names.
                    if (!track.getSplitName().equals(car.getSplitDestinationTrackName())) {
                        continue;
                    }
                }
                if (car.getRouteDestination() == rl && car.getDestinationTrack() != null) {
                    // determine if drop or move header is needed
                    printDropOrMoveCarHeader(file, car, isManifest, !IS_TWO_COLUMN_TRACK);

                    // use truncated format if there's a switch list
                    boolean isTruncate = Setup.isPrintTruncateManifestEnabled() &&
                            rl.getLocation().isSwitchListEnabled() &&
                            !train.isLocalSwitcher();

                    if (car.isUtility()) {
                        setoutUtilityCars(file, carList, car, isTruncate, isManifest);
                    } else if (isManifest && isTruncate) {
                        truncatedDropCar(file, car, isManifest);
                    } else {
                        dropCar(file, car, isManifest);
                    }
                    _dropCars = true;
                }
            }
        }
    }

    /**
     * Used to determine if car is the next to be processed when producing
     * Manifests or Switch Lists. Caboose or FRED is placed at end of the train
     * unless they are also passenger cars. Passenger cars are already blocked
     * in the car list. Passenger cars with negative block numbers are placed at
     * the front of the train, positive numbers at the end of the train. Note
     * that a car in train doesn't have a track assignment.
     * 
     * @param car the car being tested
     * @param rl  when in train's route the car is being pulled
     * @param rld the destination being tested
     * @return true if this car is the next one to be processed
     */
    public static boolean isNextCar(Car car, RouteLocation rl, RouteLocation rld) {
        return isNextCar(car, rl, rld, false);
    }

    public static boolean isNextCar(Car car, RouteLocation rl, RouteLocation rld, boolean isIgnoreTrack) {
        Train train = car.getTrain();
        if (train != null &&
                (car.getTrack() != null || isIgnoreTrack) &&
                car.getRouteLocation() == rl &&
                (rld == car.getRouteDestination() &&
                        !car.isCaboose() &&
                        !car.hasFred() &&
                        !car.isPassenger() ||
                        car.isPassenger() &&
                                car.getBlocking() < 0 &&
                                rld == train.getRoute().getBlockingLocationFrontOfTrain() ||
                        (car.isCaboose() && !car.isPassenger() ||
                                car.hasFred() && !car.isPassenger() ||
                                car.isPassenger() && car.getBlocking() >= 0) &&
                                rld == train.getRoute().getBlockingLocationRearOfTrain())) {
            return true;
        }
        return false;
    }

    private void printPickupCarHeader(PrintWriter file, Car car, boolean isManifest, boolean isTwoColumnTrack) {
        if (_printPickupHeader && !car.isLocalMove()) {
            printPickupCarHeader(file, isManifest, !IS_TWO_COLUMN_TRACK);
            _printPickupHeader = false;
            // check to see if the other headers are needed. If
            // they are identical, not needed
            if (getPickupCarHeader(isManifest, !IS_TWO_COLUMN_TRACK)
                    .equals(getDropCarHeader(isManifest, !IS_TWO_COLUMN_TRACK))) {
                _printSetoutHeader = false;
            }
            if (getPickupCarHeader(isManifest, !IS_TWO_COLUMN_TRACK)
                    .equals(getLocalMoveHeader(isManifest))) {
                _printLocalMoveHeader = false;
            }
        }
    }

    private void printDropOrMoveCarHeader(PrintWriter file, Car car, boolean isManifest, boolean isTwoColumnTrack) {
        if (_printSetoutHeader && !car.isLocalMove()) {
            printDropCarHeader(file, isManifest, !IS_TWO_COLUMN_TRACK);
            _printSetoutHeader = false;
            // check to see if the other headers are needed. If they
            // are identical, not needed
            if (getPickupCarHeader(isManifest, !IS_TWO_COLUMN_TRACK)
                    .equals(getDropCarHeader(isManifest, !IS_TWO_COLUMN_TRACK))) {
                _printPickupHeader = false;
            }
            if (getDropCarHeader(isManifest, !IS_TWO_COLUMN_TRACK).equals(getLocalMoveHeader(isManifest))) {
                _printLocalMoveHeader = false;
            }
        }
        if (_printLocalMoveHeader && car.isLocalMove()) {
            printLocalCarMoveHeader(file, isManifest);
            _printLocalMoveHeader = false;
            // check to see if the other headers are needed. If they
            // are identical, not needed
            if (getPickupCarHeader(isManifest, !IS_TWO_COLUMN_TRACK)
                    .equals(getLocalMoveHeader(isManifest))) {
                _printPickupHeader = false;
            }
            if (getDropCarHeader(isManifest, !IS_TWO_COLUMN_TRACK).equals(getLocalMoveHeader(isManifest))) {
                _printSetoutHeader = false;
            }
        }
    }

    /**
     * Produces a two column format for car pick ups and set outs. Sorted by
     * track and then by blocking order. This routine is used for the "Two
     * Column" format.
     *
     * @param file        Manifest or switch list File
     * @param train       The train
     * @param carList     List of cars for this train
     * @param rl          The RouteLocation being printed
     * @param printHeader True if new location.
     * @param isManifest  True if manifest, false if switch list.
     */
    protected void blockCarsTwoColumn(PrintWriter file, Train train, List<Car> carList, RouteLocation rl,
            boolean printHeader, boolean isManifest) {
        index = 0;
        int lineLength = getLineLength(isManifest);
        List<Track> tracks = rl.getLocation().getTracksByNameList(null);
        List<String> trackNames = new ArrayList<>();
        clearUtilityCarTypes(); // list utility cars by quantity
        if (printHeader) {
            printCarHeader(file, isManifest, !IS_TWO_COLUMN_TRACK);
        }
        for (Track track : tracks) {
            if (trackNames.contains(track.getSplitName())) {
                continue;
            }
            trackNames.add(track.getSplitName()); // use a track name once
            // block car pick ups
            for (RouteLocation rld : train.getTrainBlockingOrder()) {
                for (int k = 0; k < carList.size(); k++) {
                    Car car = carList.get(k);
                    // block cars
                    // caboose or FRED is placed at end of the train
                    // passenger cars are already blocked in the car list
                    // passenger cars with negative block numbers are placed at
                    // the front of the train, positive numbers at the end of
                    // the train.
                    if (isNextCar(car, rl, rld)) {
                        if (Setup.isSortByTrackNameEnabled() &&
                                !track.getSplitName().equals(car.getSplitTrackName())) {
                            continue;
                        }
                        _pickupCars = true;
                        String s;
                        if (car.isUtility()) {
                            s = pickupUtilityCars(carList, car, isManifest, !IS_TWO_COLUMN_TRACK);
                            if (s == null) {
                                continue;
                            }
                            s = s.trim();
                        } else {
                            s = pickupCar(car, isManifest, !IS_TWO_COLUMN_TRACK).trim();
                        }
                        s = padAndTruncate(s, lineLength / 2);
                        if (car.isLocalMove()) {
                            s = formatColorString(s, Setup.getLocalColor());
                            String sl = appendSetoutString(s, carList, car.getRouteDestination(), car, isManifest,
                                    !IS_TWO_COLUMN_TRACK);
                            // check for utility car, and local route with two
                            // or more locations
                            if (!sl.equals(s)) {
                                s = sl;
                                carList.remove(car); // done with this car, remove from list
                                k--;
                            } else {
                                s = padAndTruncate(s + VERTICAL_LINE_CHAR, getLineLength(isManifest));
                            }
                        } else {
                            s = formatColorString(s, Setup.getPickupColor());
                            s = appendSetoutString(s, carList, rl, true, isManifest, !IS_TWO_COLUMN_TRACK);
                        }
                        addLine(file, s);
                    }
                }
            }
            if (!Setup.isSortByTrackNameEnabled()) {
                break; // done
            }
        }
        while (index < carList.size()) {
            String s = padString("", lineLength / 2);
            s = appendSetoutString(s, carList, rl, false, isManifest, !IS_TWO_COLUMN_TRACK);
            String test = s.trim();
            // null line contains |
            if (test.length() > 1) {
                addLine(file, s);
            }
        }
    }

    List<Car> doneCars = new ArrayList<>();

    /**
     * Produces a two column format for car pick ups and set outs. Sorted by
     * track and then by destination. Track name in header format, track name
     * removed from format. This routine is used to generate the "Two Column by
     * Track" format.
     *
     * @param file        Manifest or switch list File
     * @param train       The train
     * @param carList     List of cars for this train
     * @param rl          The RouteLocation being printed
     * @param printHeader True if new location.
     * @param isManifest  True if manifest, false if switch list.
     */
    protected void blockCarsByTrackNameTwoColumn(PrintWriter file, Train train, List<Car> carList, RouteLocation rl,
            boolean printHeader, boolean isManifest) {
        index = 0;
        List<Track> tracks = rl.getLocation().getTracksByBlockingOrderList(null);
        List<String> trackNames = new ArrayList<>();
        doneCars.clear();
        clearUtilityCarTypes(); // list utility cars by quantity
        if (printHeader) {
            printCarHeader(file, isManifest, IS_TWO_COLUMN_TRACK);
        }
        for (Track track : tracks) {
            String trackName = track.getSplitName();
            if (trackNames.contains(trackName)) {
                continue;
            }
            // block car pick ups
            for (RouteLocation rld : train.getTrainBlockingOrder()) {
                for (Car car : carList) {
                    if (car.getTrack() != null &&
                            car.getRouteLocation() == rl &&
                            trackName.equals(car.getSplitTrackName()) &&
                            ((car.getRouteDestination() == rld && !car.isCaboose() && !car.hasFred()) ||
                                    (rld == train.getTrainTerminatesRouteLocation() &&
                                            (car.isCaboose() || car.hasFred())))) {
                        if (!trackNames.contains(trackName)) {
                            printTrackNameHeader(file, trackName, isManifest);
                        }
                        trackNames.add(trackName); // use a track name once
                        _pickupCars = true;
                        String s;
                        if (car.isUtility()) {
                            s = pickupUtilityCars(carList, car, isManifest, IS_TWO_COLUMN_TRACK);
                            if (s == null) {
                                continue;
                            }
                            s = s.trim();
                        } else {
                            s = pickupCar(car, isManifest, IS_TWO_COLUMN_TRACK).trim();
                        }
                        s = padAndTruncate(s, getLineLength(isManifest) / 2);
                        s = formatColorString(s, car.isLocalMove() ? Setup.getLocalColor() : Setup.getPickupColor());
                        s = appendSetoutString(s, trackName, carList, rl, isManifest, IS_TWO_COLUMN_TRACK);
                        addLine(file, s);
                    }
                }
            }
            for (Car car : carList) {
                if (!doneCars.contains(car) &&
                        car.getRouteDestination() == rl &&
                        trackName.equals(car.getSplitDestinationTrackName())) {
                    if (!trackNames.contains(trackName)) {
                        printTrackNameHeader(file, trackName, isManifest);
                    }
                    trackNames.add(trackName); // use a track name once
                    String s = padString("", getLineLength(isManifest) / 2);
                    String so = appendSetoutString(s, carList, rl, car, isManifest, IS_TWO_COLUMN_TRACK);
                    // check for utility car
                    if (so.equals(s)) {
                        continue;
                    }
                    String test = so.trim();
                    if (test.length() > 1) // null line contains |
                    {
                        addLine(file, so);
                    }
                }
            }
        }
    }

    protected void printTrackComments(PrintWriter file, RouteLocation rl, List<Car> carList, boolean isManifest) {
        Location location = rl.getLocation();
        if (location != null) {
            List<Track> tracks = location.getTracksByNameList(null);
            for (Track track : tracks) {
                if (isManifest && !track.isPrintManifestCommentEnabled() ||
                        !isManifest && !track.isPrintSwitchListCommentEnabled()) {
                    continue;
                }
                // any pick ups or set outs to this track?
                boolean pickup = false;
                boolean setout = false;
                for (Car car : carList) {
                    if (car.getRouteLocation() == rl && car.getTrack() != null && car.getTrack() == track) {
                        pickup = true;
                    }
                    if (car.getRouteDestination() == rl &&
                            car.getDestinationTrack() != null &&
                            car.getDestinationTrack() == track) {
                        setout = true;
                    }
                }
                // print the appropriate comment if there's one
                if (pickup && setout && !track.getCommentBothWithColor().equals(Track.NONE)) {
                    newLine(file, track.getCommentBothWithColor());
                } else if (pickup && !setout && !track.getCommentPickupWithColor().equals(Track.NONE)) {
                    newLine(file, track.getCommentPickupWithColor());
                } else if (!pickup && setout && !track.getCommentSetoutWithColor().equals(Track.NONE)) {
                    newLine(file, track.getCommentSetoutWithColor());
                }
            }
        }
    }

    protected void setPickupAndSetoutTimes(Train train, RouteLocation rl, List<RollingStock> list) {
        String expectedDepartureTime = train.getExpectedDepartureTime(rl, true);
        for (RollingStock rs : list) {
            if (rs.getRouteLocation() == rl) {
                rs.setPickupTime(expectedDepartureTime);
            }
            if (rs.getRouteDestination() == rl) {
                rs.setSetoutTime(expectedDepartureTime);
            }
        }

    }

    @edu.umd.cs.findbugs.annotations.SuppressFBWarnings(value = "SLF4J_FORMAT_SHOULD_BE_CONST",
            justification = "Only when exception")
    public static String getTrainMessage(Train train, RouteLocation rl) {
        String expectedArrivalTime = train.getExpectedArrivalTime(rl);
        String routeLocationName = rl.getSplitName();
        String msg = "";
        String messageFormatText = ""; // the text being formated in case there's an exception
        try {
            // Scheduled work at {0}
            msg = MessageFormat.format(messageFormatText = TrainManifestText
                    .getStringScheduledWork(),
                    new Object[]{routeLocationName, train.getSplitName(),
                            train.getDescription(), rl.getLocation().getDivisionName()});
            if (train.isShowArrivalAndDepartureTimesEnabled()) {
                if (rl == train.getTrainDepartsRouteLocation()) {
                    // Scheduled work at {0}, departure time {1}
                    msg = MessageFormat.format(messageFormatText = TrainManifestText
                            .getStringWorkDepartureTime(),
                            new Object[]{routeLocationName,
                                    train.getFormatedDepartureTime(), train.getSplitName(),
                                    train.getDescription(), rl.getLocation().getDivisionName()});
                } else if (!rl.getDepartureTimeHourMinutes().equals(RouteLocation.NONE) &&
                        rl != train.getTrainTerminatesRouteLocation()) {
                    // Scheduled work at {0}, departure time {1}
                    msg = MessageFormat.format(messageFormatText = TrainManifestText
                            .getStringWorkDepartureTime(),
                            new Object[]{routeLocationName, train.getExpectedDepartureTime(rl),
                                    train.getSplitName(), train.getDescription(),
                                    rl.getLocation().getDivisionName()});
                } else if (Setup.isUseDepartureTimeEnabled() &&
                        rl != train.getTrainTerminatesRouteLocation() &&
                        !expectedArrivalTime.equals(Train.ALREADY_SERVICED)) {
                    // Scheduled work at {0}, departure time {1}
                    msg = MessageFormat.format(messageFormatText = TrainManifestText
                            .getStringWorkDepartureTime(),
                            new Object[]{routeLocationName,
                                    train.getExpectedDepartureTime(rl), train.getSplitName(),
                                    train.getDescription(), rl.getLocation().getDivisionName()});
                } else if (!expectedArrivalTime.equals(Train.ALREADY_SERVICED)) {
                    // Scheduled work at {0}, arrival time {1}
                    msg = MessageFormat.format(messageFormatText = TrainManifestText
                            .getStringWorkArrivalTime(),
                            new Object[]{routeLocationName, expectedArrivalTime,
                                    train.getSplitName(), train.getDescription(),
                                    rl.getLocation().getDivisionName()});
                }
            }
            return msg;
        } catch (IllegalArgumentException e) {
            msg = Bundle.getMessage("ErrorIllegalArgument",
                    Bundle.getMessage("TitleManifestText"), e.getLocalizedMessage()) + NEW_LINE + messageFormatText;
            log.error(msg);
            log.error("Illegal argument", e);
            return msg;
        }
    }

    @edu.umd.cs.findbugs.annotations.SuppressFBWarnings(value = "SLF4J_FORMAT_SHOULD_BE_CONST",
            justification = "Only when exception")
    public static String getSwitchListTrainStatus(Train train, RouteLocation rl) {
        String expectedArrivalTime = train.getExpectedArrivalTime(rl);
        String msg = "";
        String messageFormatText = ""; // the text being formated in case there's an exception
        try {
            if (train.isLocalSwitcher()) {
                // Use Manifest text for local departure
                // Scheduled work at {0}, departure time {1}
                msg = MessageFormat.format(messageFormatText = TrainManifestText.getStringWorkDepartureTime(),
                        new Object[]{splitString(train.getTrainDepartsName()), train.getFormatedDepartureTime(),
                                train.getSplitName(), train.getDescription(),
                                rl.getLocation().getDivisionName()});
            } else if (rl == train.getTrainDepartsRouteLocation()) {
                // Departs {0} {1}bound at {2}
                msg = MessageFormat.format(messageFormatText = TrainSwitchListText.getStringDepartsAt(),
                        new Object[]{splitString(train.getTrainDepartsName()), rl.getTrainDirectionString(),
                                train.getFormatedDepartureTime()});
            } else if (Setup.isUseSwitchListDepartureTimeEnabled() &&
                    rl != train.getTrainTerminatesRouteLocation() &&
                    !train.isTrainEnRoute()) {
                // Departs {0} at {1} expected arrival {2}, arrives {3}bound
                msg = MessageFormat.format(
                        messageFormatText = TrainSwitchListText.getStringDepartsAtExpectedArrival(),
                        new Object[]{splitString(rl.getName()),
                                train.getExpectedDepartureTime(rl), expectedArrivalTime,
                                rl.getTrainDirectionString()});
            } else if (Setup.isUseSwitchListDepartureTimeEnabled() &&
                    rl == train.getCurrentRouteLocation() &&
                    rl != train.getTrainTerminatesRouteLocation() &&
                    !rl.getDepartureTimeHourMinutes().equals(RouteLocation.NONE)) {
                // Departs {0} {1}bound at {2}
                msg = MessageFormat.format(messageFormatText = TrainSwitchListText.getStringDepartsAt(),
                        new Object[]{splitString(rl.getName()), rl.getTrainDirectionString(),
                                rl.getFormatedDepartureTime()});
            } else if (train.isTrainEnRoute()) {
                if (!expectedArrivalTime.equals(Train.ALREADY_SERVICED)) {
                    // Departed {0}, expect to arrive in {1}, arrives {2}bound
                    msg = MessageFormat.format(messageFormatText = TrainSwitchListText.getStringDepartedExpected(),
                            new Object[]{splitString(train.getTrainDepartsName()), expectedArrivalTime,
                                    rl.getTrainDirectionString(), train.getCurrentLocationName()});
                }
            } else {
                // Departs {0} at {1} expected arrival {2}, arrives {3}bound
                msg = MessageFormat.format(
                        messageFormatText = TrainSwitchListText.getStringDepartsAtExpectedArrival(),
                        new Object[]{splitString(train.getTrainDepartsName()),
                                train.getFormatedDepartureTime(), expectedArrivalTime,
                                rl.getTrainDirectionString()});
            }
            return msg;
        } catch (IllegalArgumentException e) {
            msg = Bundle.getMessage("ErrorIllegalArgument",
                    Bundle.getMessage("TitleSwitchListText"), e.getLocalizedMessage()) + NEW_LINE + messageFormatText;
            log.error(msg);
            log.error("Illegal argument", e);
            return msg;
        }
    }

    int index = 0;

    /*
     * Used by two column format. Local moves (pulls and spots) are lined up
     * when using this format,
     */
    private String appendSetoutString(String s, List<Car> carList, RouteLocation rl, boolean local, boolean isManifest,
            boolean isTwoColumnTrack) {
        while (index < carList.size()) {
            Car car = carList.get(index++);
            if (local && car.isLocalMove()) {
                continue; // skip local moves
            }
            // car list is already sorted by destination track
            if (car.getRouteDestination() == rl) {
                String so = appendSetoutString(s, carList, rl, car, isManifest, isTwoColumnTrack);
                // check for utility car
                if (!so.equals(s)) {
                    return so;
                }
            }
        }
        // no set out for this line
        return s + VERTICAL_LINE_CHAR + padAndTruncate("", getLineLength(isManifest) / 2 - 1);
    }

    /*
     * Used by two column, track names shown in the columns.
     */
    private String appendSetoutString(String s, String trackName, List<Car> carList, RouteLocation rl,
            boolean isManifest, boolean isTwoColumnTrack) {
        for (Car car : carList) {
            if (!doneCars.contains(car) &&
                    car.getRouteDestination() == rl &&
                    trackName.equals(car.getSplitDestinationTrackName())) {
                doneCars.add(car);
                String so = appendSetoutString(s, carList, rl, car, isManifest, isTwoColumnTrack);
                // check for utility car
                if (!so.equals(s)) {
                    return so;
                }
            }
        }
        // no set out for this track
        return s + VERTICAL_LINE_CHAR + padAndTruncate("", getLineLength(isManifest) / 2 - 1);
    }

    /*
     * Appends to string the vertical line character, and the car set out
     * string. Used in two column format.
     */
    private String appendSetoutString(String s, List<Car> carList, RouteLocation rl, Car car, boolean isManifest,
            boolean isTwoColumnTrack) {
        _dropCars = true;
        String dropText;

        if (car.isUtility()) {
            dropText = setoutUtilityCars(carList, car, !LOCAL, isManifest, isTwoColumnTrack);
            if (dropText == null) {
                return s; // no changes to the input string
            }
        } else {
            dropText = dropCar(car, isManifest, isTwoColumnTrack).trim();
        }

        dropText = padAndTruncate(dropText.trim(), getLineLength(isManifest) / 2 - 1);
        dropText = formatColorString(dropText, car.isLocalMove() ? Setup.getLocalColor() : Setup.getDropColor());
        return s + VERTICAL_LINE_CHAR + dropText;
    }

    /**
     * Adds the car's pick up string to the output file using the truncated
     * manifest format
     *
     * @param file       Manifest or switch list File
     * @param car        The car being printed.
     * @param isManifest True if manifest, false if switch list.
     */
    protected void pickUpCarTruncated(PrintWriter file, Car car, boolean isManifest) {
        pickUpCar(file, car,
                new StringBuffer(padAndTruncateIfNeeded(Setup.getPickupCarPrefix(), Setup.getManifestPrefixLength())),
                Setup.getPickupTruncatedManifestMessageFormat(), isManifest);
    }

    /**
     * Adds the car's pick up string to the output file using the manifest or
     * switch list format
     *
     * @param file       Manifest or switch list File
     * @param car        The car being printed.
     * @param isManifest True if manifest, false if switch list.
     */
    protected void pickUpCar(PrintWriter file, Car car, boolean isManifest) {
        if (isManifest) {
            pickUpCar(file, car,
                    new StringBuffer(
                            padAndTruncateIfNeeded(Setup.getPickupCarPrefix(), Setup.getManifestPrefixLength())),
                    Setup.getPickupManifestMessageFormat(), isManifest);
        } else {
            pickUpCar(file, car, new StringBuffer(
                    padAndTruncateIfNeeded(Setup.getSwitchListPickupCarPrefix(), Setup.getSwitchListPrefixLength())),
                    Setup.getPickupSwitchListMessageFormat(), isManifest);
        }
    }

    private void pickUpCar(PrintWriter file, Car car, StringBuffer buf, String[] format, boolean isManifest) {
        car.setOrder(++_order + HYPHEN + car.getRouteDestination().getSequenceNumber());
        if (car.isLocalMove()) {
            return; // print nothing local move, see dropCar
        }
        for (String attribute : format) {
            String s = getCarAttribute(car, attribute, PICKUP, !LOCAL);
            if (!checkStringLength(buf.toString() + s, isManifest)) {
                addLine(file, buf, Setup.getPickupColor());
                buf = new StringBuffer(tab); // new line
            }
            buf.append(s);
        }
        addLine(file, buf, Setup.getPickupColor());
    }

    /**
     * Returns the pick up car string. Useful for frames like train conductor
     * and yardmaster.
     *
     * @param car              The car being printed.
     * @param isManifest       when true use manifest format, when false use
     *                         switch list format
     * @param isTwoColumnTrack True if printing using two column format sorted
     *                         by track name.
     * @return pick up car string
     */
    public String pickupCar(Car car, boolean isManifest, boolean isTwoColumnTrack) {
        StringBuffer buf = new StringBuffer();
        String[] format;
        if (isManifest && !isTwoColumnTrack) {
            format = Setup.getPickupManifestMessageFormat();
        } else if (!isManifest && !isTwoColumnTrack) {
            format = Setup.getPickupSwitchListMessageFormat();
        } else if (isManifest && isTwoColumnTrack) {
            format = Setup.getPickupTwoColumnByTrackManifestMessageFormat();
        } else {
            format = Setup.getPickupTwoColumnByTrackSwitchListMessageFormat();
        }
        for (String attribute : format) {
            buf.append(getCarAttribute(car, attribute, PICKUP, !LOCAL));
        }
        return buf.toString();
    }

    /**
     * Adds the car's set out string to the output file using the truncated
     * manifest format. Does not print out local moves. Local moves are only
     * shown on the switch list for that location.
     *
     * @param file       Manifest or switch list File
     * @param car        The car being printed.
     * @param isManifest True if manifest, false if switch list.
     */
    protected void truncatedDropCar(PrintWriter file, Car car, boolean isManifest) {
        // local move?
        if (car.isLocalMove()) {
            return; // yes, don't print local moves on train manifest
        }
        dropCar(file, car, new StringBuffer(Setup.getDropCarPrefix()), Setup.getDropTruncatedManifestMessageFormat(),
                false, isManifest);
    }

    /**
     * Adds the car's set out string to the output file using the manifest or
     * switch list format
     *
     * @param file       Manifest or switch list File
     * @param car        The car being printed.
     * @param isManifest True if manifest, false if switch list.
     */
    protected void dropCar(PrintWriter file, Car car, boolean isManifest) {
        boolean isLocal = car.isLocalMove();
        if (isManifest) {
            StringBuffer buf = new StringBuffer(
                    padAndTruncateIfNeeded(Setup.getDropCarPrefix(), Setup.getManifestPrefixLength()));
            String[] format = Setup.getDropManifestMessageFormat();
            if (isLocal) {
                buf = new StringBuffer(padAndTruncateIfNeeded(Setup.getLocalPrefix(), Setup.getManifestPrefixLength()));
                format = Setup.getLocalManifestMessageFormat();
            }
            dropCar(file, car, buf, format, isLocal, isManifest);
        } else {
            StringBuffer buf = new StringBuffer(
                    padAndTruncateIfNeeded(Setup.getSwitchListDropCarPrefix(), Setup.getSwitchListPrefixLength()));
            String[] format = Setup.getDropSwitchListMessageFormat();
            if (isLocal) {
                buf = new StringBuffer(
                        padAndTruncateIfNeeded(Setup.getSwitchListLocalPrefix(), Setup.getSwitchListPrefixLength()));
                format = Setup.getLocalSwitchListMessageFormat();
            }
            dropCar(file, car, buf, format, isLocal, isManifest);
        }
    }

    private void dropCar(PrintWriter file, Car car, StringBuffer buf, String[] format, boolean isLocal,
            boolean isManifest) {
        for (String attribute : format) {
            String s = getCarAttribute(car, attribute, !PICKUP, isLocal);
            if (!checkStringLength(buf.toString() + s, isManifest)) {
                addLine(file, buf, isLocal ? Setup.getLocalColor() : Setup.getDropColor());
                buf = new StringBuffer(tab); // new line
            }
            buf.append(s);
        }
        addLine(file, buf, isLocal ? Setup.getLocalColor() : Setup.getDropColor());
    }

    /**
     * Returns the drop car string. Useful for frames like train conductor and
     * yardmaster.
     *
     * @param car              The car being printed.
     * @param isManifest       when true use manifest format, when false use
     *                         switch list format
     * @param isTwoColumnTrack True if printing using two column format.
     * @return drop car string
     */
    public String dropCar(Car car, boolean isManifest, boolean isTwoColumnTrack) {
        StringBuffer buf = new StringBuffer();
        String[] format;
        if (isManifest && !isTwoColumnTrack) {
            format = Setup.getDropManifestMessageFormat();
        } else if (!isManifest && !isTwoColumnTrack) {
            format = Setup.getDropSwitchListMessageFormat();
        } else if (isManifest && isTwoColumnTrack) {
            format = Setup.getDropTwoColumnByTrackManifestMessageFormat();
        } else {
            format = Setup.getDropTwoColumnByTrackSwitchListMessageFormat();
        }
        // TODO the Setup.Location doesn't work correctly for the conductor
        // window due to the fact that the car can be in the train and not
        // at its starting location.
        // Therefore we use the local true to disable it.
        boolean local = false;
        if (car.getTrack() == null) {
            local = true;
        }
        for (String attribute : format) {
            buf.append(getCarAttribute(car, attribute, !PICKUP, local));
        }
        return buf.toString();
    }

    /**
     * Returns the move car string. Useful for frames like train conductor and
     * yardmaster.
     *
     * @param car        The car being printed.
     * @param isManifest when true use manifest format, when false use switch
     *                   list format
     * @return move car string
     */
    public String localMoveCar(Car car, boolean isManifest) {
        StringBuffer buf = new StringBuffer();
        String[] format;
        if (isManifest) {
            format = Setup.getLocalManifestMessageFormat();
        } else {
            format = Setup.getLocalSwitchListMessageFormat();
        }
        for (String attribute : format) {
            buf.append(getCarAttribute(car, attribute, !PICKUP, LOCAL));
        }
        return buf.toString();
    }

    List<String> utilityCarTypes = new ArrayList<>();
    private static final int UTILITY_CAR_COUNT_FIELD_SIZE = 3;

    /**
     * Add a list of utility cars scheduled for pick up from the route location
     * to the output file. The cars are blocked by destination.
     *
     * @param file       Manifest or Switch List File.
     * @param carList    List of cars for this train.
     * @param car        The utility car.
     * @param isTruncate True if manifest is to be truncated
     * @param isManifest True if manifest, false if switch list.
     */
    protected void pickupUtilityCars(PrintWriter file, List<Car> carList, Car car, boolean isTruncate,
            boolean isManifest) {
        // list utility cars by type, track, length, and load
        String[] format;
        if (isManifest) {
            format = Setup.getPickupUtilityManifestMessageFormat();
        } else {
            format = Setup.getPickupUtilitySwitchListMessageFormat();
        }
        if (isTruncate && isManifest) {
            format = Setup.createTruncatedManifestMessageFormat(format);
        }
        int count = countUtilityCars(format, carList, car, PICKUP);
        if (count == 0) {
            return; // already printed out this car type
        }
        pickUpCar(file, car,
                new StringBuffer(padAndTruncateIfNeeded(Setup.getPickupCarPrefix(),
                        isManifest ? Setup.getManifestPrefixLength() : Setup.getSwitchListPrefixLength()) +
                        SPACE +
                        padString(Integer.toString(count), UTILITY_CAR_COUNT_FIELD_SIZE)),
                format, isManifest);
    }

    /**
     * Add a list of utility cars scheduled for drop at the route location to
     * the output file.
     *
     * @param file       Manifest or Switch List File.
     * @param carList    List of cars for this train.
     * @param car        The utility car.
     * @param isTruncate True if manifest is to be truncated
     * @param isManifest True if manifest, false if switch list.
     */
    protected void setoutUtilityCars(PrintWriter file, List<Car> carList, Car car, boolean isTruncate,
            boolean isManifest) {
        boolean isLocal = car.isLocalMove();
        StringBuffer buf;
        String[] format;
        if (isLocal && isManifest) {
            buf = new StringBuffer(padAndTruncateIfNeeded(Setup.getLocalPrefix(), Setup.getManifestPrefixLength()));
            format = Setup.getLocalUtilityManifestMessageFormat();
        } else if (!isLocal && isManifest) {
            buf = new StringBuffer(padAndTruncateIfNeeded(Setup.getDropCarPrefix(), Setup.getManifestPrefixLength()));
            format = Setup.getDropUtilityManifestMessageFormat();
        } else if (isLocal && !isManifest) {
            buf = new StringBuffer(
                    padAndTruncateIfNeeded(Setup.getSwitchListLocalPrefix(), Setup.getSwitchListPrefixLength()));
            format = Setup.getLocalUtilitySwitchListMessageFormat();
        } else {
            buf = new StringBuffer(
                    padAndTruncateIfNeeded(Setup.getSwitchListDropCarPrefix(), Setup.getSwitchListPrefixLength()));
            format = Setup.getDropUtilitySwitchListMessageFormat();
        }
        if (isTruncate && isManifest) {
            format = Setup.createTruncatedManifestMessageFormat(format);
        }

        int count = countUtilityCars(format, carList, car, !PICKUP);
        if (count == 0) {
            return; // already printed out this car type
        }
        buf.append(SPACE + padString(Integer.toString(count), UTILITY_CAR_COUNT_FIELD_SIZE));
        dropCar(file, car, buf, format, isLocal, isManifest);
    }

    public String pickupUtilityCars(List<Car> carList, Car car, boolean isManifest, boolean isTwoColumnTrack) {
        int count = countPickupUtilityCars(carList, car, isManifest);
        if (count == 0) {
            return null;
        }
        String[] format;
        if (isManifest && !isTwoColumnTrack) {
            format = Setup.getPickupUtilityManifestMessageFormat();
        } else if (!isManifest && !isTwoColumnTrack) {
            format = Setup.getPickupUtilitySwitchListMessageFormat();
        } else if (isManifest && isTwoColumnTrack) {
            format = Setup.getPickupTwoColumnByTrackUtilityManifestMessageFormat();
        } else {
            format = Setup.getPickupTwoColumnByTrackUtilitySwitchListMessageFormat();
        }
        StringBuffer buf = new StringBuffer(SPACE + padString(Integer.toString(count), UTILITY_CAR_COUNT_FIELD_SIZE));
        for (String attribute : format) {
            buf.append(getCarAttribute(car, attribute, PICKUP, !LOCAL));
        }
        return buf.toString();
    }

    public int countPickupUtilityCars(List<Car> carList, Car car, boolean isManifest) {
        // list utility cars by type, track, length, and load
        String[] format;
        if (isManifest) {
            format = Setup.getPickupUtilityManifestMessageFormat();
        } else {
            format = Setup.getPickupUtilitySwitchListMessageFormat();
        }
        return countUtilityCars(format, carList, car, PICKUP);
    }

    /**
     * For the Conductor and Yardmaster windows.
     *
     * @param carList    List of cars for this train.
     * @param car        The utility car.
     * @param isLocal    True if local move.
     * @param isManifest True if manifest, false if switch list.
     * @return A string representing the work of identical utility cars.
     */
    public String setoutUtilityCars(List<Car> carList, Car car, boolean isLocal, boolean isManifest) {
        return setoutUtilityCars(carList, car, isLocal, isManifest, !IS_TWO_COLUMN_TRACK);
    }

    protected String setoutUtilityCars(List<Car> carList, Car car, boolean isLocal, boolean isManifest,
            boolean isTwoColumnTrack) {
        int count = countSetoutUtilityCars(carList, car, isLocal, isManifest);
        if (count == 0) {
            return null;
        }
        // list utility cars by type, track, length, and load
        String[] format;
        if (isLocal && isManifest && !isTwoColumnTrack) {
            format = Setup.getLocalUtilityManifestMessageFormat();
        } else if (isLocal && !isManifest && !isTwoColumnTrack) {
            format = Setup.getLocalUtilitySwitchListMessageFormat();
        } else if (!isLocal && !isManifest && !isTwoColumnTrack) {
            format = Setup.getDropUtilitySwitchListMessageFormat();
        } else if (!isLocal && isManifest && !isTwoColumnTrack) {
            format = Setup.getDropUtilityManifestMessageFormat();
        } else if (isManifest && isTwoColumnTrack) {
            format = Setup.getDropTwoColumnByTrackUtilityManifestMessageFormat();
        } else {
            format = Setup.getDropTwoColumnByTrackUtilitySwitchListMessageFormat();
        }
        StringBuffer buf = new StringBuffer(SPACE + padString(Integer.toString(count), UTILITY_CAR_COUNT_FIELD_SIZE));
        // TODO the Setup.Location doesn't work correctly for the conductor
        // window due to the fact that the car can be in the train and not
        // at its starting location.
        // Therefore we use the local true to disable it.
        if (car.getTrack() == null) {
            isLocal = true;
        }
        for (String attribute : format) {
            buf.append(getCarAttribute(car, attribute, !PICKUP, isLocal));
        }
        return buf.toString();
    }

    public int countSetoutUtilityCars(List<Car> carList, Car car, boolean isLocal, boolean isManifest) {
        // list utility cars by type, track, length, and load
        String[] format;
        if (isLocal && isManifest) {
            format = Setup.getLocalUtilityManifestMessageFormat();
        } else if (isLocal && !isManifest) {
            format = Setup.getLocalUtilitySwitchListMessageFormat();
        } else if (!isLocal && !isManifest) {
            format = Setup.getDropUtilitySwitchListMessageFormat();
        } else {
            format = Setup.getDropUtilityManifestMessageFormat();
        }
        return countUtilityCars(format, carList, car, !PICKUP);
    }

    /**
     * Scans the car list for utility cars that have the same attributes as the
     * car provided. Returns 0 if this car type has already been processed,
     * otherwise the number of cars with the same attribute.
     *
     * @param format   Message format.
     * @param carList  List of cars for this train
     * @param car      The utility car.
     * @param isPickup True if pick up, false if set out.
     * @return 0 if the car type has already been processed
     */
    protected int countUtilityCars(String[] format, List<Car> carList, Car car, boolean isPickup) {
        int count = 0;
        // figure out if the user wants to show the car's length
        boolean showLength = showUtilityCarLength(format);
        // figure out if the user want to show the car's loads
        boolean showLoad = showUtilityCarLoad(format);
        boolean showLocation = false;
        boolean showDestination = false;
        String carType = car.getTypeName().split(HYPHEN)[0];
        String carAttributes;
        // Note for car pick up: type, id, track name. For set out type, track
        // name, id (reversed).
        if (isPickup) {
            carAttributes = carType + car.getRouteLocationId() + car.getSplitTrackName();
            showDestination = showUtilityCarDestination(format);
            if (showDestination) {
                carAttributes = carAttributes + car.getRouteDestinationId();
            }
        } else {
            // set outs and local moves
            carAttributes = carType + car.getSplitDestinationTrackName() + car.getRouteDestinationId();
            showLocation = showUtilityCarLocation(format);
            if (showLocation && car.getTrack() != null) {
                carAttributes = carAttributes + car.getRouteLocationId();
            }
        }
        if (car.isLocalMove()) {
            carAttributes = carAttributes + car.getSplitTrackName();
        }
        if (showLength) {
            carAttributes = carAttributes + car.getLength();
        }
        if (showLoad) {
            carAttributes = carAttributes + car.getLoadName();
        }
        // have we already done this car type?
        if (!utilityCarTypes.contains(carAttributes)) {
            utilityCarTypes.add(carAttributes); // don't do this type again
            // determine how many cars of this type
            for (Car c : carList) {
                if (!c.isUtility()) {
                    continue;
                }
                String cType = c.getTypeName().split(HYPHEN)[0];
                if (!cType.equals(carType)) {
                    continue;
                }
                if (showLength && !c.getLength().equals(car.getLength())) {
                    continue;
                }
                if (showLoad && !c.getLoadName().equals(car.getLoadName())) {
                    continue;
                }
                if (showLocation && !c.getRouteLocationId().equals(car.getRouteLocationId())) {
                    continue;
                }
                if (showDestination && !c.getRouteDestinationId().equals(car.getRouteDestinationId())) {
                    continue;
                }
                if (car.isLocalMove() ^ c.isLocalMove()) {
                    continue;
                }
                if (isPickup &&
                        c.getRouteLocation() == car.getRouteLocation() &&
                        c.getSplitTrackName().equals(car.getSplitTrackName())) {
                    count++;
                }
                if (!isPickup &&
                        c.getRouteDestination() == car.getRouteDestination() &&
                        c.getSplitDestinationTrackName().equals(car.getSplitDestinationTrackName()) &&
                        (c.getSplitTrackName().equals(car.getSplitTrackName()) || !c.isLocalMove())) {
                    count++;
                }
            }
        }
        return count;
    }

    public void clearUtilityCarTypes() {
        utilityCarTypes.clear();
    }

    private boolean showUtilityCarLength(String[] mFormat) {
        return showUtilityCarAttribute(Setup.LENGTH, mFormat);
    }

    private boolean showUtilityCarLoad(String[] mFormat) {
        return showUtilityCarAttribute(Setup.LOAD, mFormat);
    }

    private boolean showUtilityCarLocation(String[] mFormat) {
        return showUtilityCarAttribute(Setup.LOCATION, mFormat);
    }

    private boolean showUtilityCarDestination(String[] mFormat) {
        return showUtilityCarAttribute(Setup.DESTINATION, mFormat) ||
                showUtilityCarAttribute(Setup.DEST_TRACK, mFormat);
    }

    private boolean showUtilityCarAttribute(String string, String[] mFormat) {
        for (String s : mFormat) {
            if (s.equals(string)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Writes a line to the build report file
     *
     * @param file   build report file
     * @param level  print level
     * @param string string to write
     */
    public static void addLine(PrintWriter file, String level, String string) {
        log.debug("addLine: {}", string);
        if (file != null) {
            String[] lines = string.split(NEW_LINE);
            for (String line : lines) {
                printLine(file, level, line);
            }
        }
    }

    // only used by build report
    private static void printLine(PrintWriter file, String level, String string) {
        int lineLengthMax = getLineLength(Setup.PORTRAIT, Setup.MONOSPACED, Font.PLAIN, Setup.getBuildReportFontSize());
        if (string.length() > lineLengthMax) {
            String[] words = string.split(SPACE);
            StringBuffer sb = new StringBuffer();
            for (String word : words) {
                if (sb.length() + word.length() < lineLengthMax) {
                    sb.append(word + SPACE);
                } else {
                    file.println(level + BUILD_REPORT_CHAR + SPACE + sb.toString());
                    sb = new StringBuffer(word + SPACE);
                }
            }
            string = sb.toString();
        }
        file.println(level + BUILD_REPORT_CHAR + SPACE + string);
    }

    /**
     * Writes string to file. No line length wrap or protection.
     *
     * @param file   The File to write to.
     * @param string The string to write.
     */
    protected void addLine(PrintWriter file, String string) {
        log.debug("addLine: {}", string);
        if (file != null) {
            file.println(string);
        }
    }

    /**
     * Writes a string to a file.
     *
     * @param file   The File to write to.
     * @param string The string to write.
     */
    protected void newLine(PrintWriter file, String string) {
        if (!string.isEmpty()) {
            addLine(file, string);
        }

        // this code is no longer needed, now provided in HardcopyWriter
        //        if (string.contains(TEXT_SIZE_START)) {
        //            addLine(file, string);
        //        } else {
        //            String[] lines = string.split(NEW_LINE);
        //            for (String line : lines) {
        //                String[] words = line.split(SPACE);
        //                StringBuffer sb = new StringBuffer();
        //                for (String word : words) {
        //                    if (checkStringLength(sb.toString() + word, isManifest)) {
        //                        sb.append(word + SPACE);
        //                    } else {
        //                        if (sb.length() > 0) {
        //                            sb.setLength(sb.length() - 1); // remove last space added to string
        //                            addLine(file, sb.toString());
        //                        }
        //                        sb = new StringBuffer(word + SPACE);
        //                    }
        //                }
        //                if (sb.length() > 0) {
        //                    sb.setLength(sb.length() - 1); // remove last space added to string
        //                }
        //                addLine(file, sb.toString());
        //            }
        //        }
    }

    /**
     * Adds a blank line to the file.
     *
     * @param file The File to write to.
     */
    protected void newLine(PrintWriter file) {
        file.println(BLANK_LINE);
    }

    /**
     * Splits a string (example-number) as long as the second part of the string
     * is an integer or if the first character after the hyphen is a left
     * parenthesis "(".
     *
     * @param name The string to split if necessary.
     * @return First half of the string.
     */
    public static String splitString(String name) {
        String[] splitname = name.split(HYPHEN);
        // is the hyphen followed by a number or left parenthesis?
        if (splitname.length > 1 && !splitname[1].startsWith("(")) {
            try {
                Integer.parseInt(splitname[1]);
            } catch (NumberFormatException e) {
                // no return full name
                return name.trim();
            }
        }
        return splitname[0].trim();
    }

    /**
     * Splits a string if there's a hyphen followed by a left parenthesis "-(".
     * 
     * @param name the string to split
     * @return First half of the string.
     */
    public static String splitStringLeftParenthesis(String name) {
        String[] splitname = name.split(HYPHEN);
        if (splitname.length > 1 && splitname[1].startsWith("(")) {
            return splitname[0].trim();
        }
        return name.trim();
    }

    // returns true if there's work at location
    protected boolean isThereWorkAtLocation(List<Car> carList, List<Engine> engList, RouteLocation rl) {
        if (carList != null) {
            for (Car car : carList) {
                if (car.getRouteLocation() == rl || car.getRouteDestination() == rl) {
                    return true;
                }
            }
        }
        if (engList != null) {
            for (Engine eng : engList) {
                if (eng.getRouteLocation() == rl || eng.getRouteDestination() == rl) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * returns true if the train has work at the location
     *
     * @param train    The Train.
     * @param location The Location.
     * @return true if the train has work at the location
     */
    public static boolean isThereWorkAtLocation(Train train, Location location) {
        if (isThereWorkAtLocation(train, location, InstanceManager.getDefault(CarManager.class).getList(train))) {
            return true;
        }
        if (isThereWorkAtLocation(train, location, InstanceManager.getDefault(EngineManager.class).getList(train))) {
            return true;
        }
        return false;
    }

    private static boolean isThereWorkAtLocation(Train train, Location location, List<? extends RollingStock> list) {
        for (RollingStock rs : list) {
            if ((rs.getRouteLocation() != null &&
                    rs.getTrack() != null &&
                    rs.getRouteLocation().getSplitName()
                            .equals(location.getSplitName())) ||
                    (rs.getRouteDestination() != null &&
                            rs.getRouteDestination().getSplitName().equals(location.getSplitName()))) {
                return true;
            }
        }
        return false;
    }

    protected void addCarsLocationUnknown(PrintWriter file, boolean isManifest) {
        List<Car> cars = carManager.getCarsLocationUnknown();
        if (cars.size() == 0) {
            return; // no cars to search for!
        }
        newLine(file);
        newLine(file, Setup.getMiaComment());
        if (Setup.isPrintHeadersEnabled()) {
            printHorizontalLine1(file, isManifest);
            newLine(file, SPACE + getHeader(Setup.getMissingCarMessageFormat(), false, false, false));
            printHorizontalLine2(file, isManifest);
        }
        for (Car car : cars) {
            addSearchForCar(file, car);
        }
    }

    private void addSearchForCar(PrintWriter file, Car car) {
        StringBuffer buf = new StringBuffer();
        String[] format = Setup.getMissingCarMessageFormat();
        for (String attribute : format) {
            buf.append(getCarAttribute(car, attribute, false, false));
        }
        newLine(file, buf.toString());
    }

    /*
     * Gets an engine's attribute String. Returns empty if there isn't an
     * attribute and not using the tabular feature. isPickup true when engine is
     * being picked up.
     */
    private String getEngineAttribute(Engine engine, String attribute, boolean isPickup) {
        if (!attribute.equals(Setup.BLANK)) {
            String s = SPACE + getEngineAttrib(engine, attribute, isPickup);
            if (Setup.isTabEnabled() || !s.isBlank()) {
                return s;
            }
        }
        return "";
    }

    /*
     * Can not use String case statement since Setup.MODEL, etc, are not fixed
     * strings.
     */
    private String getEngineAttrib(Engine engine, String attribute, boolean isPickup) {
        if (attribute.equals(Setup.MODEL)) {
            return padAndTruncateIfNeeded(splitStringLeftParenthesis(engine.getModel()),
                    InstanceManager.getDefault(EngineModels.class).getMaxNameLength());
        } else if (attribute.equals(Setup.HP)) {
            return padAndTruncateIfNeeded(engine.getHp(), 5) +
                    (Setup.isPrintHeadersEnabled() ? "" : TrainManifestHeaderText.getStringHeader_Hp());
        } else if (attribute.equals(Setup.CONSIST)) {
            return padAndTruncateIfNeeded(engine.getConsistName(),
                    InstanceManager.getDefault(ConsistManager.class).getMaxNameLength());
        } else if (attribute.equals(Setup.DCC_ADDRESS)) {
            return padAndTruncateIfNeeded(engine.getDccAddress(),
                    TrainManifestHeaderText.getStringHeader_DCC_Address().length());
        } else if (attribute.equals(Setup.COMMENT)) {
            return padAndTruncateIfNeeded(engine.getComment(), engineManager.getMaxCommentLength());
        }
        return getRollingStockAttribute(engine, attribute, isPickup, false);
    }

    /*
     * Gets a car's attribute String. Returns empty if there isn't an attribute
     * and not using the tabular feature. isPickup true when car is being picked
     * up. isLocal true when car is performing a local move.
     */
    private String getCarAttribute(Car car, String attribute, boolean isPickup, boolean isLocal) {
        if (!attribute.equals(Setup.BLANK)) {
            String s = SPACE + getCarAttrib(car, attribute, isPickup, isLocal);
            if (Setup.isTabEnabled() || !s.isBlank()) {
                return s;
            }
        }
        return "";
    }

    private String getCarAttrib(Car car, String attribute, boolean isPickup, boolean isLocal) {
        if (attribute.equals(Setup.LOAD)) {
            return ((car.isCaboose() && !Setup.isPrintCabooseLoadEnabled()) ||
                    (car.isPassenger() && !Setup.isPrintPassengerLoadEnabled()))
                            ? padAndTruncateIfNeeded("",
                                    InstanceManager.getDefault(CarLoads.class).getMaxNameLength())
                            : padAndTruncateIfNeeded(car.getLoadName().split(HYPHEN)[0],
                                    InstanceManager.getDefault(CarLoads.class).getMaxNameLength());
        } else if (attribute.equals(Setup.LOAD_TYPE)) {
            return padAndTruncateIfNeeded(car.getLoadType(),
                    TrainManifestHeaderText.getStringHeader_Load_Type().length());
        } else if (attribute.equals(Setup.HAZARDOUS)) {
            return (car.isHazardous() ? Setup.getHazardousMsg()
                    : padAndTruncateIfNeeded("", Setup.getHazardousMsg().length()));
        } else if (attribute.equals(Setup.DROP_COMMENT)) {
            return padAndTruncateIfNeeded(car.getDropComment(),
                    InstanceManager.getDefault(CarLoads.class).getMaxLoadCommentLength());
        } else if (attribute.equals(Setup.PICKUP_COMMENT)) {
            return padAndTruncateIfNeeded(car.getPickupComment(),
                    InstanceManager.getDefault(CarLoads.class).getMaxLoadCommentLength());
        } else if (attribute.equals(Setup.KERNEL)) {
            return padAndTruncateIfNeeded(splitString(car.getKernelName()),
                    InstanceManager.getDefault(KernelManager.class).getMaxNameLength());
        } else if (attribute.equals(Setup.KERNEL_SIZE)) {
            if (car.isLead()) {
                return padAndTruncateIfNeeded(Integer.toString(car.getKernel().getSize()), 2);
            }
            return SPACE + SPACE; // assumes that kernel size is 99 or less
        } else if (attribute.equals(Setup.RWE)) {
            if (!car.getReturnWhenEmptyDestinationName().equals(Car.NONE)) {
                // format RWE destination and track name
                String rweAndTrackName = car.getSplitReturnWhenEmptyDestinationName();
                if (!car.getReturnWhenEmptyDestTrackName().equals(Car.NONE)) {
                    rweAndTrackName = rweAndTrackName + "," + SPACE + car.getSplitReturnWhenEmptyDestinationTrackName();
                }
                return Setup.isPrintHeadersEnabled()
                        ? padAndTruncateIfNeeded(rweAndTrackName, locationManager.getMaxLocationAndTrackNameLength())
                        : padAndTruncateIfNeeded(
                                TrainManifestHeaderText.getStringHeader_RWE() + SPACE + rweAndTrackName,
                                locationManager.getMaxLocationAndTrackNameLength() +
                                        TrainManifestHeaderText.getStringHeader_RWE().length() +
                                        3);
            }
            return padAndTruncateIfNeeded("", locationManager.getMaxLocationAndTrackNameLength());
        } else if (attribute.equals(Setup.FINAL_DEST)) {
            return Setup.isPrintHeadersEnabled()
                    ? padAndTruncateIfNeeded(car.getSplitFinalDestinationName(),
                            locationManager.getMaxLocationNameLength())
                    : padAndTruncateIfNeeded(
                            TrainManifestText.getStringFinalDestination() +
                                    SPACE +
                                    car.getSplitFinalDestinationName(),
                            locationManager.getMaxLocationNameLength() +
                                    TrainManifestText.getStringFinalDestination().length() +
                                    1);
        } else if (attribute.equals(Setup.FINAL_DEST_TRACK)) {
            // format final destination and track name
            String FDAndTrackName = car.getSplitFinalDestinationName();
            if (!car.getFinalDestinationTrackName().equals(Car.NONE)) {
                FDAndTrackName = FDAndTrackName + "," + SPACE + car.getSplitFinalDestinationTrackName();
            }
            return Setup.isPrintHeadersEnabled()
                    ? padAndTruncateIfNeeded(FDAndTrackName, locationManager.getMaxLocationAndTrackNameLength() + 2)
                    : padAndTruncateIfNeeded(TrainManifestText.getStringFinalDestination() + SPACE + FDAndTrackName,
                            locationManager.getMaxLocationAndTrackNameLength() +
                                    TrainManifestText.getStringFinalDestination().length() +
                                    3);
        } else if (attribute.equals(Setup.DIVISION)) {
            return padAndTruncateIfNeeded(car.getDivisionName(),
                    InstanceManager.getDefault(DivisionManager.class).getMaxDivisionNameLength());
        } else if (attribute.equals(Setup.BLOCKING_ORDER)) {
            if (car.isPassenger()) {
                return padAndTruncateIfNeeded(Integer.toString(car.getBlocking()), 3);
            }
            return SPACE + SPACE + SPACE; // assumes that blocking order is +/- 99
        } else if (attribute.equals(Setup.COMMENT)) {
            return padAndTruncateIfNeeded(car.getComment(), carManager.getMaxCommentLength());
        }
        return getRollingStockAttribute(car, attribute, isPickup, isLocal);
    }

    private String getRollingStockAttribute(RollingStock rs, String attribute, boolean isPickup, boolean isLocal) {
        try {
            if (attribute.equals(Setup.ORDER)) {
                return padAndTruncateIfNeeded(rs.getOrder(), 5);
            } else if (attribute.equals(Setup.NUMBER)) {
                return padAndTruncateIfNeeded(splitString(rs.getNumber()), Control.max_len_string_print_road_number);
            } else if (attribute.equals(Setup.ROAD)) {
                String road = rs.getRoadName().split(HYPHEN)[0];
                return padAndTruncateIfNeeded(road, InstanceManager.getDefault(CarRoads.class).getMaxNameLength());
            } else if (attribute.equals(Setup.TYPE)) {
                String type = rs.getTypeName().split(HYPHEN)[0];
                return padAndTruncateIfNeeded(type, InstanceManager.getDefault(CarTypes.class).getMaxNameLength());
            } else if (attribute.equals(Setup.LENGTH)) {
                return padAndTruncateIfNeeded(rs.getLength() + Setup.getLengthUnitAbv(),
                        InstanceManager.getDefault(CarLengths.class).getMaxNameLength());
            } else if (attribute.equals(Setup.WEIGHT)) {
                return padAndTruncateIfNeeded(Integer.toString(rs.getAdjustedWeightTons()),
                        Control.max_len_string_weight_name) +
                        (Setup.isPrintHeadersEnabled() ? "" : TrainManifestHeaderText.getStringHeader_Weight());
            } else if (attribute.equals(Setup.COLOR)) {
                return padAndTruncateIfNeeded(rs.getColorName(),
                        InstanceManager.getDefault(CarColors.class).getMaxNameLength());
            } else if (((attribute.equals(Setup.LOCATION)) && (isPickup || isLocal)) ||
                    (attribute.equals(Setup.TRACK) && isPickup)) {
                return Setup.isPrintHeadersEnabled()
                        ? padAndTruncateIfNeeded(rs.getSplitTrackName(),
                                locationManager.getMaxTrackNameLength())
                        : padAndTruncateIfNeeded(
                                TrainManifestText.getStringFrom() + SPACE + rs.getSplitTrackName(),
                                TrainManifestText.getStringFrom().length() +
                                        locationManager.getMaxTrackNameLength() +
                                        1);
            } else if (attribute.equals(Setup.LOCATION) && !isPickup && !isLocal) {
                return Setup.isPrintHeadersEnabled()
                        ? padAndTruncateIfNeeded(rs.getSplitLocationName(),
                                locationManager.getMaxLocationNameLength())
                        : padAndTruncateIfNeeded(
                                TrainManifestText.getStringFrom() + SPACE + rs.getSplitLocationName(),
                                locationManager.getMaxLocationNameLength() +
                                        TrainManifestText.getStringFrom().length() +
                                        1);
            } else if (attribute.equals(Setup.DESTINATION) && isPickup) {
                if (Setup.isPrintHeadersEnabled()) {
                    return padAndTruncateIfNeeded(rs.getSplitDestinationName(),
                            locationManager.getMaxLocationNameLength());
                }
                if (Setup.isTabEnabled()) {
                    return padAndTruncateIfNeeded(
                            TrainManifestText.getStringDest() + SPACE + rs.getSplitDestinationName(),
                            TrainManifestText.getStringDest().length() +
                                    locationManager.getMaxLocationNameLength() +
                                    1);
                } else {
                    return TrainManifestText.getStringDestination() +
                            SPACE +
                            rs.getSplitDestinationName();
                }
            } else if ((attribute.equals(Setup.DESTINATION) || attribute.equals(Setup.TRACK)) && !isPickup) {
                return Setup.isPrintHeadersEnabled()
                        ? padAndTruncateIfNeeded(rs.getSplitDestinationTrackName(),
                                locationManager.getMaxTrackNameLength())
                        : padAndTruncateIfNeeded(
                                TrainManifestText.getStringTo() +
                                        SPACE +
                                        rs.getSplitDestinationTrackName(),
                                locationManager.getMaxTrackNameLength() +
                                        TrainManifestText.getStringTo().length() +
                                        1);
            } else if (attribute.equals(Setup.DEST_TRACK)) {
                // format destination name and destination track name
                String destAndTrackName =
                        rs.getSplitDestinationName() + "," + SPACE + rs.getSplitDestinationTrackName();
                return Setup.isPrintHeadersEnabled()
                        ? padAndTruncateIfNeeded(destAndTrackName,
                                locationManager.getMaxLocationAndTrackNameLength() + 2)
                        : padAndTruncateIfNeeded(TrainManifestText.getStringDest() + SPACE + destAndTrackName,
                                locationManager.getMaxLocationAndTrackNameLength() +
                                        TrainManifestText.getStringDest().length() +
                                        3);
            } else if (attribute.equals(Setup.OWNER)) {
                return padAndTruncateIfNeeded(rs.getOwnerName(),
                        InstanceManager.getDefault(CarOwners.class).getMaxNameLength());
            } else if (attribute.equals(Setup.LAST_TRAIN)) {
                String lastTrainName = padAndTruncateIfNeeded(rs.getLastTrainName(),
                        InstanceManager.getDefault(TrainManager.class).getMaxTrainNameLength());
                return Setup.isPrintHeadersEnabled() ? lastTrainName
                        : TrainManifestHeaderText.getStringHeader_Last_Train() + SPACE + lastTrainName;
            } else if (attribute.equals(Setup.LAST_MOVED)) {
                // date format: 05/19/2026 07:12:58
                return padAndTruncateIfNeeded(rs.getLastDate(), RollingStock.DATE_TIME_LENGTH);
            } else if (attribute.equals(Setup.LAST_LOCATION)) {
                return padAndTruncateIfNeeded(rs.getLastLocationName(), locationManager.getMaxLocationNameLength());
                // the three utility attributes that don't get printed but need to
                // be tabbed out
            } else if (attribute.equals(Setup.NO_NUMBER)) {
                return padAndTruncateIfNeeded("",
                        Control.max_len_string_print_road_number - (UTILITY_CAR_COUNT_FIELD_SIZE + 1));
            } else if (attribute.equals(Setup.NO_ROAD)) {
                return padAndTruncateIfNeeded("", InstanceManager.getDefault(CarRoads.class).getMaxNameLength());
            } else if (attribute.equals(Setup.NO_COLOR)) {
                return padAndTruncateIfNeeded("", InstanceManager.getDefault(CarColors.class).getMaxNameLength());
            } // there are four truncated manifest attributes
            else if (attribute.equals(Setup.NO_DEST_TRACK)) {
                return Setup.isPrintHeadersEnabled()
                        ? padAndTruncateIfNeeded("", locationManager.getMaxLocationAndTrackNameLength() + 1)
                        : "";
            } else if ((attribute.equals(Setup.NO_LOCATION) && !isPickup) ||
                    (attribute.equals(Setup.NO_DESTINATION) && isPickup)) {
                return Setup.isPrintHeadersEnabled()
                        ? padAndTruncateIfNeeded("", locationManager.getMaxLocationNameLength())
                        : "";
            } else if (attribute.equals(Setup.NO_TRACK) ||
                    attribute.equals(Setup.NO_LOCATION) ||
                    attribute.equals(Setup.NO_DESTINATION)) {
                return Setup.isPrintHeadersEnabled()
                        ? padAndTruncateIfNeeded("", locationManager.getMaxTrackNameLength())
                        : "";
            } else if (attribute.equals(Setup.TAB)) {
                return createTabIfNeeded(Setup.getTab1Length() - 1);
            } else if (attribute.equals(Setup.TAB2)) {
                return createTabIfNeeded(Setup.getTab2Length() - 1);
            } else if (attribute.equals(Setup.TAB3)) {
                return createTabIfNeeded(Setup.getTab3Length() - 1);
            }
            // something isn't right!
            return Bundle.getMessage("ErrorPrintOptions", attribute);

        } catch (ArrayIndexOutOfBoundsException e) {
            if (attribute.equals(Setup.ROAD)) {
                return padAndTruncateIfNeeded("", InstanceManager.getDefault(CarRoads.class).getMaxNameLength());
            } else if (attribute.equals(Setup.TYPE)) {
                return padAndTruncateIfNeeded("", InstanceManager.getDefault(CarTypes.class).getMaxNameLength());
            }
            // something isn't right!
            return Bundle.getMessage("ErrorPrintOptions", attribute);
        }
    }

    /**
     * Two column header format. Left side pick ups, right side set outs
     *
     * @param file             Manifest or switch list File.
     * @param isManifest       True if manifest, false if switch list.
     * @param isTwoColumnTrack True if two column with track name.
     */
    public void printEngineHeader(PrintWriter file, boolean isManifest, boolean isTwoColumnTrack) {
        int lineLength = getLineLength(isManifest);
        printHorizontalLine(file, isManifest);
        if (Setup.isPrintHeadersEnabled()) {
            if (!Setup.getPickupEnginePrefix().isBlank() || !Setup.getDropEnginePrefix().isBlank()) {
                // center engine pick up and set out text
                String s = padAndTruncate(tabString(Setup.getPickupEnginePrefix().trim(),
                        lineLength / 4 - Setup.getPickupEnginePrefix().length() / 2), lineLength / 2) +
                        VERTICAL_LINE_CHAR +
                        tabString(Setup.getDropEnginePrefix(),
                                lineLength / 4 - Setup.getDropEnginePrefix().length() / 2);
                s = padAndTruncate(s, lineLength);
                addLine(file, s);
                printHorizontalLine1(file, isManifest);
            }

            String s = padAndTruncate(getPickupEngineHeader(isTwoColumnTrack), lineLength / 2);
            s = padAndTruncate(s + VERTICAL_LINE_CHAR + getDropEngineHeader(isTwoColumnTrack), lineLength);
            addLine(file, s);
            printHorizontalLine2(file, isManifest);
        }
    }

    public void printPickupEngineHeader(PrintWriter file, boolean isManifest) {
        int lineLength = getLineLength(isManifest);
        printHorizontalLine1(file, isManifest);
        String s = padAndTruncate(
                createTabIfNeeded(Setup.getManifestPrefixLength() + 1) + getPickupEngineHeader(!IS_TWO_COLUMN_TRACK),
                lineLength);
        addLine(file, s);
        printHorizontalLine2(file, isManifest);
    }

    public void printDropEngineHeader(PrintWriter file, boolean isManifest) {
        int lineLength = getLineLength(isManifest);
        printHorizontalLine1(file, isManifest);
        String s = padAndTruncate(
                createTabIfNeeded(Setup.getManifestPrefixLength() + 1) + getDropEngineHeader(!IS_TWO_COLUMN_TRACK),
                lineLength);
        addLine(file, s);
        printHorizontalLine2(file, isManifest);
    }

    /**
     * Prints the two column header for cars. Left side pick ups, right side set
     * outs.
     *
     * @param file             Manifest or Switch List File
     * @param isManifest       True if manifest, false if switch list.
     * @param isTwoColumnTrack True if two column format using track names.
     */
    public void printCarHeader(PrintWriter file, boolean isManifest, boolean isTwoColumnTrack) {
        int lineLength = getLineLength(isManifest);
        printHorizontalLine(file, isManifest);
        if (Setup.isPrintHeadersEnabled()) {
            // center pick up and set out text
            String s = padAndTruncate(
                    tabString(Setup.getPickupCarPrefix(), lineLength / 4 - Setup.getPickupCarPrefix().length() / 2),
                    lineLength / 2) +
                    VERTICAL_LINE_CHAR +
                    tabString(Setup.getDropCarPrefix(), lineLength / 4 - Setup.getDropCarPrefix().length() / 2);
            s = padAndTruncate(s, lineLength);
            addLine(file, s);
            printHorizontalLine1(file, isManifest);

            s = padAndTruncate(getPickupCarHeader(isManifest, isTwoColumnTrack), lineLength / 2);
            s = padAndTruncate(s + VERTICAL_LINE_CHAR + getDropCarHeader(isManifest, isTwoColumnTrack), lineLength);
            addLine(file, s);
            printHorizontalLine2(file, isManifest);
        }
    }

    public void printPickupCarHeader(PrintWriter file, boolean isManifest, boolean isTwoColumnTrack) {
        if (Setup.isPrintHeadersEnabled()) {
            printHorizontalLine1(file, isManifest);
            String s = padAndTruncate(createTabIfNeeded(Setup.getManifestPrefixLength() + 1) +
                    getPickupCarHeader(isManifest, isTwoColumnTrack), getLineLength(isManifest));
            addLine(file, s);
            printHorizontalLine2(file, isManifest);
        }
    }

    public void printDropCarHeader(PrintWriter file, boolean isManifest, boolean isTwoColumnTrack) {
        if (!Setup.isPrintHeadersEnabled() || getDropCarHeader(isManifest, isTwoColumnTrack).isBlank()) {
            return;
        }
        printHorizontalLine1(file, isManifest);
        String s = padAndTruncate(
                createTabIfNeeded(Setup.getManifestPrefixLength() + 1) + getDropCarHeader(isManifest, isTwoColumnTrack),
                getLineLength(isManifest));
        addLine(file, s);
        printHorizontalLine2(file, isManifest);
    }

    public void printLocalCarMoveHeader(PrintWriter file, boolean isManifest) {
        if (!Setup.isPrintHeadersEnabled()) {
            return;
        }
        printHorizontalLine1(file, isManifest);
        String s = padAndTruncate(
                createTabIfNeeded(Setup.getManifestPrefixLength() + 1) + getLocalMoveHeader(isManifest),
                getLineLength(isManifest));
        addLine(file, s);
        printHorizontalLine2(file, isManifest);
    }

    public String getPickupEngineHeader(boolean isTwoColumnTrack) {
        if (!isTwoColumnTrack) {
            return getHeader(Setup.getPickupEngineMessageFormat(), PICKUP, !LOCAL, ENGINE);
        } else {
            return getHeader(Setup.getPickupEngineTwoColumnByTrackMessageFormat(), PICKUP, !LOCAL, ENGINE);
        }
    }

    public String getDropEngineHeader(boolean isTwoColumnTrack) {
        if (!isTwoColumnTrack) {
            return getHeader(Setup.getDropEngineMessageFormat(), !PICKUP, !LOCAL, ENGINE);
        } else {
            return getHeader(Setup.getDropEngineTwoColumnByTrackMessageFormat(), !PICKUP, !LOCAL, ENGINE);
        }
    }

    public String getPickupCarHeader(boolean isManifest, boolean isTwoColumnTrack) {
        if (isManifest && !isTwoColumnTrack) {
            return getHeader(Setup.getPickupManifestMessageFormat(), PICKUP, !LOCAL, !ENGINE);
        } else if (!isManifest && !isTwoColumnTrack) {
            return getHeader(Setup.getPickupSwitchListMessageFormat(), PICKUP, !LOCAL, !ENGINE);
        } else if (isManifest && isTwoColumnTrack) {
            return getHeader(Setup.getPickupTwoColumnByTrackManifestMessageFormat(), PICKUP, !LOCAL, !ENGINE);
        } else {
            return getHeader(Setup.getPickupTwoColumnByTrackSwitchListMessageFormat(), PICKUP, !LOCAL, !ENGINE);
        }
    }

    public String getDropCarHeader(boolean isManifest, boolean isTwoColumnTrack) {
        if (isManifest && !isTwoColumnTrack) {
            return getHeader(Setup.getDropManifestMessageFormat(), !PICKUP, !LOCAL, !ENGINE);
        } else if (!isManifest && !isTwoColumnTrack) {
            return getHeader(Setup.getDropSwitchListMessageFormat(), !PICKUP, !LOCAL, !ENGINE);
        } else if (isManifest && isTwoColumnTrack) {
            return getHeader(Setup.getDropTwoColumnByTrackManifestMessageFormat(), !PICKUP, !LOCAL, !ENGINE);
        } else {
            return getHeader(Setup.getDropTwoColumnByTrackSwitchListMessageFormat(), !PICKUP, !LOCAL, !ENGINE);
        }
    }

    public String getLocalMoveHeader(boolean isManifest) {
        if (isManifest) {
            return getHeader(Setup.getLocalManifestMessageFormat(), !PICKUP, LOCAL, !ENGINE);
        } else {
            return getHeader(Setup.getLocalSwitchListMessageFormat(), !PICKUP, LOCAL, !ENGINE);
        }
    }

    private String getHeader(String[] format, boolean isPickup, boolean isLocal, boolean isEngine) {
        StringBuffer buf = new StringBuffer();
        for (String attribute : format) {
            if (attribute.equals(Setup.BLANK)) {
                continue;
            }
            if (attribute.equals(Setup.ORDER)) {
                buf.append(padAndTruncateIfNeeded(TrainManifestHeaderText.getStringHeader_Order(),
                        5) + SPACE);
            } else if (attribute.equals(Setup.ROAD)) {
                buf.append(padAndTruncateIfNeeded(TrainManifestHeaderText.getStringHeader_Road(),
                        InstanceManager.getDefault(CarRoads.class).getMaxNameLength()) + SPACE);
            } else if (attribute.equals(Setup.NUMBER) && !isEngine) {
                buf.append(padAndTruncateIfNeeded(TrainManifestHeaderText.getStringHeader_Number(),
                        Control.max_len_string_print_road_number) + SPACE);
            } else if (attribute.equals(Setup.NUMBER) && isEngine) {
                buf.append(padAndTruncateIfNeeded(TrainManifestHeaderText.getStringHeader_EngineNumber(),
                        Control.max_len_string_print_road_number) + SPACE);
            } else if (attribute.equals(Setup.TYPE)) {
                buf.append(padAndTruncateIfNeeded(TrainManifestHeaderText.getStringHeader_Type(),
                        InstanceManager.getDefault(CarTypes.class).getMaxNameLength()) + SPACE);
            } else if (attribute.equals(Setup.MODEL)) {
                buf.append(padAndTruncateIfNeeded(TrainManifestHeaderText.getStringHeader_Model(),
                        InstanceManager.getDefault(EngineModels.class).getMaxNameLength()) + SPACE);
            } else if (attribute.equals(Setup.HP)) {
                buf.append(padAndTruncateIfNeeded(TrainManifestHeaderText.getStringHeader_Hp(),
                        5) + SPACE);
            } else if (attribute.equals(Setup.CONSIST)) {
                buf.append(padAndTruncateIfNeeded(TrainManifestHeaderText.getStringHeader_Consist(),
                        InstanceManager.getDefault(ConsistManager.class).getMaxNameLength()) + SPACE);
            } else if (attribute.equals(Setup.DCC_ADDRESS)) {
                buf.append(padAndTruncateIfNeeded(TrainManifestHeaderText.getStringHeader_DCC_Address(),
                        TrainManifestHeaderText.getStringHeader_DCC_Address().length()) + SPACE);
            } else if (attribute.equals(Setup.KERNEL)) {
                buf.append(padAndTruncateIfNeeded(TrainManifestHeaderText.getStringHeader_Kernel(),
                        InstanceManager.getDefault(KernelManager.class).getMaxNameLength()) + SPACE);
            } else if (attribute.equals(Setup.KERNEL_SIZE)) {
                buf.append("   "); // assume kernel size is 99 or less
            } else if (attribute.equals(Setup.LOAD)) {
                buf.append(padAndTruncateIfNeeded(TrainManifestHeaderText.getStringHeader_Load(),
                        InstanceManager.getDefault(CarLoads.class).getMaxNameLength()) + SPACE);
            } else if (attribute.equals(Setup.LOAD_TYPE)) {
                buf.append(padAndTruncateIfNeeded(TrainManifestHeaderText.getStringHeader_Load_Type(),
                        TrainManifestHeaderText.getStringHeader_Load_Type().length()) + SPACE);
            } else if (attribute.equals(Setup.COLOR)) {
                buf.append(padAndTruncateIfNeeded(TrainManifestHeaderText.getStringHeader_Color(),
                        InstanceManager.getDefault(CarColors.class).getMaxNameLength()) + SPACE);
            } else if (attribute.equals(Setup.OWNER)) {
                buf.append(padAndTruncateIfNeeded(TrainManifestHeaderText.getStringHeader_Owner(),
                        InstanceManager.getDefault(CarOwners.class).getMaxNameLength()) + SPACE);
            } else if (attribute.equals(Setup.LENGTH)) {
                buf.append(padAndTruncateIfNeeded(TrainManifestHeaderText.getStringHeader_Length(),
                        InstanceManager.getDefault(CarLengths.class).getMaxNameLength()) + SPACE);
            } else if (attribute.equals(Setup.WEIGHT)) {
                buf.append(padAndTruncateIfNeeded(TrainManifestHeaderText.getStringHeader_Weight(),
                        Control.max_len_string_weight_name) + SPACE);
            } else if (attribute.equals(Setup.TRACK)) {
                buf.append(padAndTruncateIfNeeded(TrainManifestHeaderText.getStringHeader_Track(),
                        locationManager.getMaxTrackNameLength()) + SPACE);
            } else if (attribute.equals(Setup.LOCATION) && (isPickup || isLocal)) {
                buf.append(padAndTruncateIfNeeded(TrainManifestHeaderText.getStringHeader_Location(),
                        locationManager.getMaxTrackNameLength()) + SPACE);
            } else if (attribute.equals(Setup.LOCATION) && !isPickup) {
                buf.append(padAndTruncateIfNeeded(TrainManifestHeaderText.getStringHeader_Location(),
                        locationManager.getMaxLocationNameLength()) + SPACE);
            } else if (attribute.equals(Setup.DESTINATION) && !isPickup) {
                buf.append(padAndTruncateIfNeeded(TrainManifestHeaderText.getStringHeader_Destination(),
                        locationManager.getMaxTrackNameLength()) + SPACE);
            } else if (attribute.equals(Setup.DESTINATION) && isPickup) {
                buf.append(padAndTruncateIfNeeded(TrainManifestHeaderText.getStringHeader_Destination(),
                        locationManager.getMaxLocationNameLength()) + SPACE);
            } else if (attribute.equals(Setup.DEST_TRACK)) {
                buf.append(padAndTruncateIfNeeded(TrainManifestHeaderText.getStringHeader_Dest_Track(),
                        locationManager.getMaxLocationAndTrackNameLength() + 2) + SPACE);
            } else if (attribute.equals(Setup.FINAL_DEST)) {
                buf.append(padAndTruncateIfNeeded(TrainManifestHeaderText.getStringHeader_Final_Dest(),
                        locationManager.getMaxLocationNameLength()) + SPACE);
            } else if (attribute.equals(Setup.FINAL_DEST_TRACK)) {
                buf.append(padAndTruncateIfNeeded(TrainManifestHeaderText.getStringHeader_Final_Dest_Track(),
                        locationManager.getMaxLocationAndTrackNameLength() + 2) + SPACE);
            } else if (attribute.equals(Setup.HAZARDOUS)) {
                buf.append(padAndTruncateIfNeeded(TrainManifestHeaderText.getStringHeader_Hazardous(),
                        Setup.getHazardousMsg().length()) + SPACE);
            } else if (attribute.equals(Setup.RWE)) {
                buf.append(padAndTruncateIfNeeded(TrainManifestHeaderText.getStringHeader_RWE(),
                        locationManager.getMaxLocationAndTrackNameLength()) + SPACE);
            } else if (attribute.equals(Setup.COMMENT)) {
                buf.append(padAndTruncateIfNeeded(TrainManifestHeaderText.getStringHeader_Comment(),
                        isEngine ? engineManager.getMaxCommentLength() : carManager.getMaxCommentLength()) + SPACE);
            } else if (attribute.equals(Setup.DROP_COMMENT)) {
                buf.append(padAndTruncateIfNeeded(TrainManifestHeaderText.getStringHeader_Drop_Comment(),
                        InstanceManager.getDefault(CarLoads.class).getMaxLoadCommentLength()) + SPACE);
            } else if (attribute.equals(Setup.PICKUP_COMMENT)) {
                buf.append(padAndTruncateIfNeeded(TrainManifestHeaderText.getStringHeader_Pickup_Comment(),
                        InstanceManager.getDefault(CarLoads.class).getMaxLoadCommentLength()) + SPACE);
            } else if (attribute.equals(Setup.DIVISION)) {
                buf.append(padAndTruncateIfNeeded(TrainManifestHeaderText.getStringHeader_Division(),
                        InstanceManager.getDefault(DivisionManager.class).getMaxDivisionNameLength()) + SPACE);
            } else if (attribute.equals(Setup.BLOCKING_ORDER)) {
                buf.append("    "); // assume blocking order +/- 99
            } else if (attribute.equals(Setup.LAST_TRAIN)) {
                buf.append(padAndTruncateIfNeeded(TrainManifestHeaderText.getStringHeader_Last_Train(),
                        InstanceManager.getDefault(TrainManager.class).getMaxTrainNameLength()) + SPACE);
            } else if (attribute.equals(Setup.LAST_MOVED)) {
                buf.append(padAndTruncateIfNeeded(TrainManifestHeaderText.getStringHeader_Last_Moved(),
                        RollingStock.DATE_TIME_LENGTH) + SPACE);
            } else if (attribute.equals(Setup.LAST_LOCATION)) {
                buf.append(padAndTruncateIfNeeded(TrainManifestHeaderText.getStringHeader_Last_Location(),
                        InstanceManager.getDefault(LocationManager.class).getMaxLocationNameLength()) + SPACE);
            } else if (attribute.equals(Setup.TAB)) {
                buf.append(createTabIfNeeded(Setup.getTab1Length()));
            } else if (attribute.equals(Setup.TAB2)) {
                buf.append(createTabIfNeeded(Setup.getTab2Length()));
            } else if (attribute.equals(Setup.TAB3)) {
                buf.append(createTabIfNeeded(Setup.getTab3Length()));
            } else {
                buf.append(attribute + SPACE);
            }
        }
        return buf.toString().stripTrailing();
    }

    protected void printTrackNameHeader(PrintWriter file, String trackName, boolean isManifest) {
        printHorizontalLine2(file, isManifest);
        int lineLength = getLineLength(isManifest);
        String s = padAndTruncate(tabString(trackName.trim(), lineLength / 4 - trackName.trim().length() / 2),
                lineLength / 2) +
                VERTICAL_LINE_CHAR +
                tabString(trackName.trim(), lineLength / 4 - trackName.trim().length() / 2);
        s = padAndTruncate(s, lineLength);
        addLine(file, s);
        if (Setup.isPrintHeaderLine3Enabled()) {
            printHorizontalLine(file, isManifest);
        }
    }

    public void printHorizontalLine1(PrintWriter file, boolean isManifest) {
        if (Setup.isPrintHeaderLine1Enabled()) {
            printHorizontalLine(file, isManifest);
        }
    }

    public void printHorizontalLine2(PrintWriter file, boolean isManifest) {
        if (Setup.isPrintHeaderLine2Enabled()) {
            printHorizontalLine(file, isManifest);
        }
    }

    public void printHorizontalLine3(PrintWriter file, boolean isManifest) {
        if (Setup.isPrintHeadersEnabled() && Setup.isPrintHeaderLine3Enabled() ||
                !Setup.getManifestFormat().equals(Setup.STANDARD_FORMAT)) {
            printHorizontalLine(file, isManifest);
        }
    }

    /**
     * Prints a line across the entire page.
     *
     * @param file       The File to print to.
     * @param isManifest True if manifest, false if switch list.
     */
    public void printHorizontalLine(PrintWriter file, boolean isManifest) {
        printHorizontalLine(file, 0, getLineLength(isManifest));
    }

    public void printHorizontalLine(PrintWriter file, int start, int end) {
        StringBuffer sb = new StringBuffer();
        while (start-- > 0) {
            sb.append(SPACE);
        }
        while (end-- > 0) {
            sb.append(HORIZONTAL_LINE_CHAR);
        }
        addLine(file, sb.toString());
    }

    public static String getISO8601Date(boolean isModelYear) {
        Calendar calendar = Calendar.getInstance();
        // use the JMRI Timebase (which may be a fast clock).
        calendar.setTime(jmri.InstanceManager.getDefault(jmri.Timebase.class).getTime());
        if (isModelYear && !Setup.getYearModeled().isEmpty()) {
            try {
                calendar.set(Calendar.YEAR, Integer.parseInt(Setup.getYearModeled().trim()));
            } catch (NumberFormatException e) {
                return Setup.getYearModeled();
            }
        }
        return (new StdDateFormat()).format(calendar.getTime());
    }

    public static String getDate(LocalDateTime date) {
        DateTimeFormatter formater = DateTimeFormatter.ofPattern("M/dd/yyyy HH:mm"); // NOI18N
        if (Setup.is12hrFormatEnabled()) {
            formater = DateTimeFormatter.ofPattern("M/dd/yyyy hh:mm a"); // NOI18N
        }
        return formater.format(date);
    }

    public static String getDate(boolean isModelYear) {
        Calendar calendar = Calendar.getInstance();
        // use the JMRI Timebase (which may be a fast clock).
        calendar.setTime(jmri.InstanceManager.getDefault(jmri.Timebase.class).getTime());
        if (isModelYear && !Setup.getYearModeled().equals(Setup.NONE)) {
            try {
                calendar.set(Calendar.YEAR, Integer.parseInt(Setup.getYearModeled().trim()));
            } catch (NumberFormatException e) {
                return Setup.getYearModeled();
            }
        }
        LocalDateTime localDateTime = LocalDateTime.ofInstant(calendar.getTime().toInstant(), ZoneId.systemDefault());
        return TrainCommon.getDate(localDateTime);
    }

    public static LocalDateTime convertStringToLocalDateTime(String date) {
        if (!date.isBlank()) {
            // create a date object from the string.
            try {
                // try MM/dd/yyyy HH:mm:ss
                DateTimeFormatter formatter = DateTimeFormatter.ofPattern("MM/dd/yyyy HH:mm:ss"); // NOI18N
                return LocalDateTime.parse(date, formatter);
            } catch (DateTimeParseException pe1) {
                // try the old 12 hour format (no seconds)
                try {
                    DateTimeFormatter formatter = DateTimeFormatter.ofPattern("MM/dd/yyyy hh:mm a"); // NOI18N
                    return LocalDateTime.parse(date, formatter);
                } catch (DateTimeParseException pe2) {
                    try {
                        // try 24hour clock (no seconds)
                        DateTimeFormatter formatter = DateTimeFormatter.ofPattern("MM/dd/yyyy HH:mm"); // NOI18N
                        return LocalDateTime.parse(date, formatter);
                    } catch (DateTimeParseException pe3) {
                        log.debug("Not able to parse date: {}", date);
                    }
                }
            }
        }
        return null; // there was no date specified.
    }

    /*
     * Converts String time DAYS:HH:MM and DAYS:HH:MM AM/PM to minutes from
     * midnight. Note that the string time could be blank, and in that case
     * returns 0 minutes.
     */
    public static int convertStringTime(String time) {
        int minutes = 0;
        boolean hrFormat = false;
        String[] splitTimePM = time.split(SPACE);
        if (splitTimePM.length > 1) {
            hrFormat = true;
            if (splitTimePM[1].equals(Bundle.getMessage("PM"))) {
                minutes = 12 * 60;
            }
        }
        String[] splitTime = splitTimePM[0].split(":");

        if (splitTime.length > 2) {
            // days:hrs:minutes
            if (hrFormat && splitTime[1].equals("12")) {
                splitTime[1] = "00";
            }
            minutes += 24 * 60 * Integer.parseInt(splitTime[0]);
            minutes += 60 * Integer.parseInt(splitTime[1]);
            minutes += Integer.parseInt(splitTime[2]);
        } else if (splitTime.length == 2) {
            // hrs:minutes
            if (hrFormat && splitTime[0].equals("12")) {
                splitTime[0] = "00";
            }
            minutes += 60 * Integer.parseInt(splitTime[0]);
            minutes += Integer.parseInt(splitTime[1]);
        }
        log.debug("convert time {} to minutes {}", time, minutes);
        return minutes;
    }

    public String convertMinutesTime(int minutes) {
        int days = minutes / (24 * 60);
        int h = (minutes - (days * 24 * 60)) / 60;
        String sHours = String.format("%02d", h);
        int m = minutes - days * 24 * 60 - h * 60;
        String sMinutes = String.format("%02d", m);
        return Integer.toString(days) + ":" + sHours + ":" + sMinutes;
    }

    /**
     * Pads out a string by adding spaces to the end of the string, and will
     * remove characters from the end of the string if the string exceeds the
     * field size.
     *
     * @param s         The string to pad.
     * @param fieldSize The maximum length of the string.
     * @return A String the specified length
     */
    public static String padAndTruncateIfNeeded(String s, int fieldSize) {
        if (Setup.isTabEnabled()) {
            return padAndTruncate(s, fieldSize);
        }
        return s;
    }

    public static String padAndTruncate(String s, int fieldSize) {
        s = padString(s, fieldSize);
        if (s.length() > fieldSize) {
            s = s.substring(0, fieldSize);
        }
        return s;
    }

    /**
     * Adjusts string to be a certain number of characters by adding spaces to
     * the end of the string.
     *
     * @param s         The string to pad
     * @param fieldSize The fixed length of the string.
     * @return A String the specified length
     */
    public static String padString(String s, int fieldSize) {
        StringBuffer buf = new StringBuffer(s);
        while (buf.length() < fieldSize) {
            buf.append(SPACE);
        }
        return buf.toString();
    }

    /**
     * Creates a String of spaces to create a tab for text. Tabs must be
     * enabled. Setup.isTabEnabled()
     * 
     * @param tabSize the length of tab
     * @return tab
     */
    public static String createTabIfNeeded(int tabSize) {
        if (Setup.isTabEnabled()) {
            return tabString("", tabSize);
        }
        return "";
    }

    protected static String tabString(String s, int tabSize) {
        StringBuffer buf = new StringBuffer();
        // TODO this doesn't consider the length of s string.
        while (buf.length() < tabSize) {
            buf.append(SPACE);
        }
        buf.append(s);
        return buf.toString();
    }

    /**
     * Returns the line length for manifest or switch list printout.
     * 
     * @param isManifest True if manifest.
     * @return line length for manifest or switch list.
     */
    public static int getLineLength(boolean isManifest) {
        return getLineLength(isManifest ? Setup.getManifestOrientation() : Setup.getSwitchListOrientation(),
                Setup.getFontName(), Font.PLAIN, Setup.getManifestFontSize());
    }

    public static int getManifestHeaderLineLength() {
        return getLineLength(Setup.getManifestOrientation(), "SansSerif", Font.ITALIC, Setup.getManifestFontSize());
    }

    private static int getLineLength(String orientation, String fontName, int fontStyle, int fontSize) {
        Integer charsPerLine = InstanceManager.getDefault(TrainManager.class).getHardcopyWriterLineLength(fontName,
                fontStyle, fontSize, getPageSize(orientation), orientation.equals(Setup.LANDSCAPE));
        if (charsPerLine == null) {
            // first try using hardcopywriter to get number of characters per line
            charsPerLine = getCharsPerLineHardcopyWriter(orientation, fontName, fontStyle, fontSize);
            if (charsPerLine == null) {
                charsPerLine = getCharsPerLine(orientation, fontName, fontStyle, fontSize);
            }
            log.debug("Number of characters per line {}, fontName: {}, fontStyle {}, fontSize {}", charsPerLine,
                    fontName,
                    fontStyle, fontSize);
            InstanceManager.getDefault(TrainManager.class).setHardcopyWriterLineLength(fontName,
                    fontStyle, fontSize, getPageSize(orientation), orientation.equals(Setup.LANDSCAPE), charsPerLine);
        }
        return charsPerLine;
    }

    private static Integer getCharsPerLineHardcopyWriter(String orientation, String fontName, int fontStyle,
            int fontSize) {
        // get hand held or half page dimensions in DPI
        Dimension pageSize = getFullPageSizeDPI(orientation);

        double leftmargin = .5 * 72;
        double rightmargin = .5 * 72;
        double topmargin = .5 * 72;
        double bottommargin = .5 * 72;

        if (orientation.equals(Setup.RECEIPT)) {
            leftmargin = .2 * 72;
            rightmargin = .2 * 72;
        }

        Integer charsPerLine = null;
        try (HardcopyWriter writer =
                new HardcopyWriter(fontName, fontStyle, fontSize, leftmargin, rightmargin, topmargin,
                        bottommargin, orientation.equals(Setup.LANDSCAPE),
                        pageSize)) {

            charsPerLine = writer.getCharactersPerLine();

        } catch (HardcopyWriter.PrintCanceledException ex) {
            log.debug("Print canceled");
        }
        log.debug("orientation: {}, fontName: {}, fontStyle: {}, fontSize {}, chars/line: {}", orientation, fontName,
                fontStyle, fontSize, charsPerLine);
        return charsPerLine;
    }

    /**
     * Returns null if standard paper size, otherwise paper dimensions for hand
     * held or half page in DPI.
     * 
     * @param orientation paper size
     * @return null if landscape or portrait
     */
    public static Dimension getFullPageSizeDPI(String orientation) {
        Dimension pageSize = null;
        if (orientation.equals(Setup.HANDHELD) || orientation.equals(Setup.HALFPAGE)) {
            // add margins to page size
            pageSize = new Dimension((getPageSize(orientation).width + PAPER_MARGINS.width),
                    (getPageSize(orientation).height + PAPER_MARGINS.height));
        }
        // 2.25 inch paper width
        if (orientation.equals(Setup.RECEIPT)) {
            // margins .1 inch width
            pageSize = new Dimension((getPageSize(orientation).width + RECEIPT_MARGINS.width),
                    (getPageSize(orientation).height + RECEIPT_MARGINS.height));
        }
        return pageSize;
    }

    // backup method for determining characters per line
    private static int getCharsPerLine(String orientation, String fontName, int fontStyle, int fontSize) {
        Font font = new Font(fontName, fontStyle, fontSize); // NOI18N
        JLabel label = new JLabel();
        FontMetrics metrics = label.getFontMetrics(font);
        int charwidth = metrics.charWidth('m');
        if (charwidth == 0) {
            log.error("Line length charater width equal to zero. font size: {}, fontName: {}", fontSize, fontName);
            charwidth = fontSize / 2; // create a reasonable character width
        }
        // compute lines and columns within margins
        int charsPerLine = getPageSize(orientation).width / charwidth;
        return charsPerLine;
    }

    /**
     * Checks to see if the string fits on the page.
     *
     * @return false if string length is longer than page width.
     */
    private boolean checkStringLength(String string, boolean isManifest) {
        // ignore color and bold controls when determining line length
        string = getOnlyText(string);
        return string.length() <= getLineLength(isManifest);
    }

    protected static final Dimension PAPER_MARGINS = new Dimension(84, 72);
    protected static final Dimension RECEIPT_MARGINS = new Dimension(28, 72);

    public static Dimension getPageSize(String orientation) {
        // page size has been adjusted to account for margins of .5
        // Dimension(72, 72) left & right, top & bottom margins
        Dimension pagesize = new Dimension(523, 720); // Portrait 8.5 x 11
        if (orientation.equals(Setup.LANDSCAPE)) {
            pagesize = new Dimension(720, 523); // 11 x 8.5
        }
        if (orientation.equals(Setup.HALFPAGE)) {
            pagesize = new Dimension(261, 720); // 4.25 x 11
        }
        if (orientation.equals(Setup.HANDHELD)) {
            pagesize = new Dimension(206, 720); // 3.25 x 11
        }
        if (orientation.equals(Setup.RECEIPT)) {
            // page size has been adjusted to account for margins of .2
            pagesize = new Dimension(136, 720); // 2.25 x 11 (58mm)
        }
        return pagesize;
    }

    /**
     * Produces a string using commas and spaces between the strings provided in
     * the array. Does not check for embedded commas in the string array.
     *
     * @param array The string array to be formated.
     * @return formated string using commas and spaces
     */
    public static String formatStringToCommaSeparated(String[] array) {
        StringBuffer sbuf = new StringBuffer("");
        for (String s : array) {
            if (s != null) {
                sbuf = sbuf.append(s + "," + SPACE);
            }
        }
        if (sbuf.length() > 2) {
            sbuf.setLength(sbuf.length() - 2); // remove trailing separators
        }
        return sbuf.toString();
    }

    private void addLine(PrintWriter file, StringBuffer buf, Color color) {
        String s = buf.toString();
        if (!s.isBlank()) {
            addLine(file, formatColorString(s, color));
        }
    }

    /**
     * Adds HTML like color text control characters around a string. Note that
     * black is the standard text color, and if black is requested no control
     * characters are added.
     * 
     * @param text  the text to be modified
     * @param color the color the text is to be printed
     * @return formated text with color modifiers
     */
    public static String formatColorString(String text, Color color) {
        return formatColorString(text, color, false);
    }

    public static String formatColorString(String text, Color color, boolean isBold) {
        String s = text;
        if (!color.equals(Color.black)) {
            s = TEXT_COLOR_START + ColorUtil.colorToColorName(color) + TEXT_COLOR_DONE + text + TEXT_COLOR_END;
        }
        if (isBold) {
            s = TEXT_BOLD + s + TEXT_BOLD_END;
        }
        return s;
    }

    public static String getOnlyText(String string) {
        string = getTextSizeString(string);
        string = getTextColorString(string);
        string = getTextBoldString(string);
        string = getTextItalicString(string);
        return string;
    }

    public static String getTextColorString(String string) {
        String text = string;
        while (text.contains(TEXT_COLOR_START) || text.contains(TEXT_COLOR_END)) {
            text = stripColorControlCharacters(text);
        }
        return text;
    }

    /**
     * Removes the color text control characters around the desired string
     * 
     * @param string the string with control characters
     * @return pure text
     */
    private static String stripColorControlCharacters(String string) {
        String text = string;
        if (string.contains(TEXT_COLOR_START)) {
            text = string.substring(0, string.indexOf(TEXT_COLOR_START)) +
                    string.substring(string.indexOf(TEXT_COLOR_DONE, string.indexOf(TEXT_COLOR_START)) +
                            TEXT_COLOR_DONE.length());
        }
        if (text.contains(TEXT_COLOR_END)) {
            text = text.substring(0, text.indexOf(TEXT_COLOR_END)) +
                    string.substring(string.indexOf(TEXT_COLOR_END) + TEXT_COLOR_END.length());
        }
        return text;
    }

    public static Color getTextColor(String string) {
        Color color = Color.black;
        if (string.contains(TEXT_COLOR_START)) {
            try {
                String c = string.substring(string.indexOf(TEXT_COLOR_START) + TEXT_COLOR_START.length(),
                        string.indexOf(TEXT_COLOR_DONE, string.indexOf(TEXT_COLOR_START)));

                color = ColorUtil.stringToColor(c);
            } catch (
                    IllegalArgumentException |
                    StringIndexOutOfBoundsException e) {
                log.error("Exception when getting text color: {} {}", string, e.getLocalizedMessage());
            }
        }
        return color;
    }

    public static String getTextColorName(String string) {
        return ColorUtil.colorToColorName(getTextColor(string));
    }

    public static String getTextBoldString(String string) {
        String text = string;
        while (text.contains(TEXT_BOLD) || text.contains(TEXT_BOLD_END)) {
            text = stripStyleControlCharacters(text, TEXT_BOLD, TEXT_BOLD_END);
        }
        return text;
    }

    public static boolean isTextBold(String string) {
        return (!isTextUserModified(string) && string.contains(TEXT_BOLD));
    }

    public static String getTextItalicString(String string) {
        String text = string;
        while (text.contains(TEXT_ITALIC) || text.contains(TEXT_ITALIC_END)) {
            text = stripStyleControlCharacters(text, TEXT_ITALIC, TEXT_ITALIC_END);
        }
        return text;
    }

    private static String stripStyleControlCharacters(String text, String startStyle, String endStyle) {
        if (text.contains(startStyle)) {
            text = text.substring(0, text.indexOf(startStyle)) +
                    text.substring(text.indexOf(startStyle) + startStyle.length());
        }
        if (text.contains(endStyle)) {
            text = text.substring(0, text.indexOf(endStyle)) +
                    text.substring(text.indexOf(endStyle) + endStyle.length());
        }
        return text;
    }

    public static int getFontSize(String string) {
        int fontSize = 0;
        if (string.contains(TEXT_SIZE_START)) {
            String size = string.substring(string.indexOf(TEXT_SIZE_START) + TEXT_SIZE_START.length(),
                    string.indexOf(TEXT_SIZE_DONE, string.indexOf(TEXT_SIZE_START)));
            try {
                fontSize = Integer.parseInt(size);
            } catch (NumberFormatException e) {
                log.error("Font size not an integer: {} Text: {} {}", size, string, e.getLocalizedMessage());
                fontSize = Setup.getManifestFontSize();
            }
        }
        return fontSize;
    }

    public static String getTextSizeString(String string) {
        String text = string;
        while (text.contains(TEXT_SIZE_START) || text.contains(TEXT_SIZE_END)) {
            text = stripSizeControlCharacters(text);
        }
        return text;
    }

    private static String stripSizeControlCharacters(String string) {
        String text = string;
        if (string.contains(TEXT_SIZE_START)) {
            text = string.substring(0, string.indexOf(TEXT_SIZE_START)) +
                    string.substring(
                            string.indexOf(TEXT_SIZE_DONE, string.indexOf(TEXT_SIZE_START)) + TEXT_SIZE_DONE.length());
        }
        if (text.contains(TEXT_SIZE_END)) {
            text = text.substring(0, text.indexOf(TEXT_SIZE_END)) +
                    string.substring(string.indexOf(TEXT_SIZE_END) + TEXT_SIZE_END.length());
        }
        return text;
    }

    /**
     * Used to determine if user has modified the text with bold and color
     * controls. If there are two or more bold or color controls, then user
     * modified text. If there is only one bold and/or color control they have
     * to be at the start and end of the text string, otherwise modified by
     * user.
     * 
     * @param string the string to test
     * @return true if modified by user
     */
    public static boolean isTextUserModified(String string) {
        String text = string;
        // current GUI doesn't provide user font size change or italic characters 
        if (text.contains(TEXT_SIZE_START) ||
                text.contains(TEXT_SIZE_END) ||
                text.contains(TEXT_ITALIC) ||
                text.contains(TEXT_ITALIC_END)) {
            return true;
        }
        int count = 0;
        while (text.contains(TEXT_BOLD) || text.contains(TEXT_BOLD_END)) {
            text = stripStyleControlCharacters(text, TEXT_BOLD, TEXT_BOLD_END);
            count++;
        }
        if (count > 1) {
            return true; // two or more bold controls
        }
        if (count == 1) {
            // if bold at start and end bold at end then program added
            String[] test = string.split(TEXT_BOLD);
            if (!test[0].isBlank()) {
                return true;
            }
            test = string.split(TEXT_BOLD_END);
            if (test.length > 1 && !test[1].isBlank()) {
                return true;
            }
        }
        count = 0;
        String textColor = string;
        while (textColor.contains(TEXT_COLOR_START) || textColor.contains(TEXT_COLOR_END)) {
            textColor = stripColorControlCharacters(textColor);
            count++;
        }
        if (count == 1) {
            // if color controls at start and end then program added
            String[] test = text.split(TEXT_COLOR_START);
            if (!test[0].isBlank()) {
                return true;
            }
            test = text.split(TEXT_COLOR_END);
            if (test.length > 1 && !test[1].isBlank()) {
                return true;
            }
        }
        return count > 1;
    }

    private static final Logger log = LoggerFactory.getLogger(TrainCommon.class);
}
