#!/usr/bin/env python3
"""Put test release notes together for a production release note, without KeithMerg's points.

    python3 scripts/release-notes-without-KeithMerg.py ../website/releasenotes/jmri5.19.*.shtml > all.shtml

Use it in place of cat. It prints the files one after another, leaving out each point (<li>) that

  - has <!--KeithMerg--> after it, or
  - starts with one of the texts at the end of this file: his points in the notes of 5.19.1 to 5.19.3, which were
    written before he began to mark them.

Everything else is printed as it is. What replaces the points left out is in
help/en/releasenotes/jmri5.20-KeithMerg-summary.shtml: add that file afterwards, or give it as one of the files (it is
printed whole). How many points were left out of each file is written to the terminal, not to all.shtml.
"""
import html
import re
import sys

MARK = "<!--KeithMerg-->"
SUMMARY = re.compile(r"<!--KeithMerg summary-->.*?<!--end of KeithMerg summary-->", re.S)
TOKEN = re.compile(r"<!--.*?-->|<(/?)(ul|ol|li)\b[^>]*>", re.S | re.I)


def items(text):
    """The [start, end, parent] of each <li> in a text; one that is never closed ends where its list does."""
    found, open_tags = [], []

    def close(item, end):
        found[item][1] = end

    for t in TOKEN.finditer(text):
        if t.group(2) is None:
            continue    # a comment
        tag = t.group(2).lower()
        if t.group(1):  # a closing tag: it closes whatever was opened inside it, too
            while open_tags and tag in [o[0] for o in open_tags]:
                name, item = open_tags.pop()
                if name == "li":
                    close(item, t.end() if tag == "li" else t.start())
                if name == tag:
                    break
        else:
            if tag == "li" and open_tags and open_tags[-1][0] == "li":
                close(open_tags.pop()[1], t.start())
            parent = next((o[1] for o in reversed(open_tags) if o[0] == "li"), None)
            if tag == "li":
                found.append([t.start(), len(text), parent])
            open_tags.append((tag, len(found) - 1))
    return found


def key(text):
    """A point's text without what may differ between the draft and the released note: spaces, case, its prefix."""
    return re.sub(r"^(Since JMRI [\d.]+|Train tracking:) ", "", " ".join(text.split())).lower().replace(" ", "")


def without(text, starts):
    """The text without the points to leave out, and how many there were."""
    kept = SUMMARY.search(text)
    if kept:
        before, n1 = without(text[:kept.start()], starts)
        after, n2 = without(text[kept.end():], starts)
        return before + kept.group(0) + after, n1 + n2
    found = items(text)
    out = set()
    for i, (start, end, parent) in enumerate(found):
        words = html.unescape(re.sub(r"<!--.*?-->|<[^>]+>", " ", text[start:end], flags=re.S))
        if parent not in out and (text[end:].lstrip().startswith(MARK) or key(words).startswith(starts)):
            out.add(i)
    count = len(out)
    # a point that only introduced others, all left out, goes with them
    for i in range(len(found)):
        inner = [j for j, f in enumerate(found) if f[2] == i]
        if inner and out.issuperset(inner):
            out.add(i)
    done, pos = [], 0
    for i in sorted(out):
        start, end, parent = found[i]
        if parent in out:
            continue
        rest = text[end:]
        if rest.lstrip().startswith(MARK):
            end += rest.index(MARK) + len(MARK)
        line = text.rfind("\n", 0, start) + 1
        if not text[line:start].strip():
            start = line
        if text[end:end + 1] == "\n":
            end += 1
        done.append(text[pos:start])
        pos = end
    return "".join(done) + text[pos:], count


def main():
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    starts = tuple(key(s) for s in STARTS.strip().split("\n") if s and not s.startswith("#"))
    for name in sys.argv[1:]:
        with open(name, encoding="utf-8") as f:
            text, n = without(f.read(), starts)
        sys.stdout.write(text)
        print("%s: %d points left out" % (name, n), file=sys.stderr)


STARTS = """
# 5.19.1
# - New warnings
Dispatcher: with "Place train name in allocated
# - Hardware Support
For developers: a test that closes a connection
# - Hardware Support / CBUS
CBUS Console: with event highlighting on, the
For developers: a CBUS connection now reports
CBUS throttles: when several throttles are asked
CBUS sensors, turnouts and lights: each frame
The CBUS simulator delivers its frames in the
CBUS over a network connection (the MERG CAN-network
Simulated trains run on CAN Simulation connections:
# - Hardware Support / LocoNet
LocoNet sensors now give raw state listeners
# - Dispatcher
With "Place train name in allocated Blocks" on,
An automatic train waiting for a stop sensor
Terminating an automatic train no longer freezes
For developers: each Active Train now refers
For developers: a placed train record now follows
With automatic allocation, an automatic train is no longer held for good in a
New option Wait Where Trains Can Stop , off unless
A Section can have a stop point for each direction,
A Block change that an automatic train handles
Place train name in allocated Blocks no longer
Section.setNameInBlocks is no longer used either;
# - Layout Editor
Layout Editor panels now repaint only the track
A large panel using Layout Block routing no longer
# - LogixNG
Clock and Time Since Midnight expressions on
The Block expression can compare a Block's allocated
When a LogixNG is loaded and an item it uses,
Execute action, Last result of digital expression
A Sequence that doesn't run continuously runs
# - Preferences
Moving or resizing a window no longer rewrites
# - Signals
A Signal Mast no longer keeps changing between
# - Signals / Signal Systems
BR-2003 now defines the junction indicator (feather)
# - Signals / Signal Heads
Deleting a signal head that is flashing no longer
# - Throttle
Code and scripts can now be told when each speed
For developers: each throttle manager now reports
For developers: a train record now keeps the
For developers: where a train's leading end is
# - Turnouts, Lights, Sensors and other elements
Sensors have a new setting, Detects: what the
A Block's Edit window, on its Physical Details
When the user name of a sensor, turnout or other
The Block Table has an Allocated Value column,
# - Warrants
The Layout Scale in Warrant preferences now offers
# - Web Server
The JSON block object adds allocatedValue , the
A page that still loads /js/jquery-2.2.4.min.js
# - Miscellaneous
Consists: a failed CV19 write for an advanced
For developers: a train record now follows its
A fault in one of JMRI's timed tasks no longer
Monitors and the system console: a full window
Quitting JMRI, and closing the CBUS or LCC Hub
A new window, Tools > Train Tracking > Set-up
A train with the same name as a built Operations
Where a train has been placed in a Block (by
The Train Tracking help page is now in the help's
For developers: a new train record ( jmri.TrainRecord
The operator can now tell train tracking where
For developers: a new page, Writing Tests with
In a profile whose connections are all simulators (the
For developers: simulated trains can carry an
For developers: tests and scripts can set faults
A new help page, Tools: Simulated Trains, describes
# 5.19.2
# - New warnings
Train tracking no longer places a train from
A turnout lock now holds on every system, not
# - Hardware Support
XpressNet, Roco Z21 and DCC4PC: a "busy" answer
A serial connection that recovers from a failure
Connections (NCE, C/MRI, CAN, XpressNet and others):
GridConnect network connections, used for CBUS
# - Hardware Support / CBUS
CBUS Node Manager: dragging the divider between
CBUS Node Manager: a node's CAN ID is now taken
CBUS Node Manager, VLCB nodes: parameter 20 is
CBUS Node Manager: a CANSERVO with firmware 2H
The Node Manager now drops a frame with fewer
Quitting JMRI with a serial CAN adapter (eg.
The CBUS simulator can answer turnout commands
The CBUS simulator can make frames take the time
# - Hardware Support / C/MRI
Deleting a node in the node configuration window
# - Hardware Support / DCC++ and DCC-EX
Simulated trains can run on a DCC-EX Simulator
The DCC-EX Simulator connection no longer logs
# - Hardware Support / Direct
Direct throttles now send their speed (before,
# - Hardware Support / EasyDCC
Simulated trains obey an EasyDCC Simulator connection's
# - Hardware Support / Lenz XPressNet
A turnout commanded straight after the other
Simulated trains obey an XpressNet Simulator
Starting an XpressNet connection could hang for
# - Hardware Support / LocoNet
Simulated trains run on a LocoNet Simulator connection.
# - Hardware Support / Marklin CS2
DCC locos now get 128 speed steps, and the command
# - Hardware Support / MERG
When a message to a connection can't be sent
# - Hardware Support / MRC
Simulated trains obey an MRC Simulator connection's
# - Hardware Support / NCE
Simulated trains obey an NCE Simulator connection's
# - Hardware Support / OpenLCB / LCC
An OpenLCB sensor, turnout or light, or the OpenLCB
# - Hardware Support / Roco z21/Z21
Z21 connections no longer log exceptions when
Simulated trains obey a Z21 Simulator connection's
# - Hardware Support / SPROG
Simulated trains obey a SPROG Simulator connection's
# - Hardware Support / TAMS
Simulated trains obey a TAMS Simulator connection's
# - Hardware Support / TMCC
Simulated trains obey a TMCC Simulator connection's
Simulated trains on a TMCC Simulator connection
# - DecoderPro
Closing a programmer window soon after a CV read
# - Dispatcher
Dispatcher's Options now offer the CUSTOM layout
Tools > Train Tracking > Set-up Checks now says
With automatic allocation and the new option
New Stop Short By column in the Signal Mast table,
New options in the New Train window, shown when
A stop planned from a speed profile now ends
The New Train window's Stop by distance row is
With automatic allocation, an automatic train is no longer held for good by a
The Auto Allocator no longer stops allocating
Deleting a Section no longer leaves it listening
A "Head and Tail" train's Sections are no longer
Tools > Train Tracking > Set-up Checks now lists a Section's
Fixed an automatic train slowing to its stopping
Dispatcher's Activate New Train window has a
When a train starts in a Block that contains
With "Trust Known Turnouts" off, a turnout Dispatcher
An automatic train waiting for a turnout to finish
With Auto Allocate on, allocating a Section by
Allocate Extra and extendActiveTrainsPath now
An automatic train with a speed factor other
A "Reset When Done" train started part way along
A warning now says when a stopping sensor stopped
A Transit pre-start action with no delay no longer
A ghost Block with a length now has its sensor
The new option "Track Trains through Dark Blocks"
When the Dispatcher options ask for Auto Allocate
An automatic train ending its trip in a one-Block
The Transit Table has a new Tools > Transit Actions
A new option, Hold Automatic Trains While Track
An Active Train set to <none> in the Activate
Sections: A Section can be set as not for some
# - Layout Editor
Layout Editor has a new Edit menu with Undo (Ctrl+Z)
On a Layout Editor panel in operating mode, the
Layout Editor's Marker menu has a new option,
Layout Editor's Options menu has a new option,
Layout Editor panels now repaint only the turnout,
Where a solid block line is drawn over track
Layout Block routing tables are now complete
Generate Block Sections makes one Section for
# - Logix
The LRoute initializer Logix is no longer run
# - LogixNG
The Throttle and Throttle function actions have
New Train tracking expression: true when a Block
# - Meters and MeterFrames
Closing one of two meter windows showing the
# - Panel Editor
A memory or block contents label showing a roster
A Block Contents icon showing the train a Block
On a panel, Throttle on a loco marker's menu
# - Permissions
Fixed a race that could stop the Permissions
# - Roster
JMRI can now record how long each loco runs,
Roster entries have a new Wheel Overhang (mm)
New: Check Starting and Stopping Settings, in
New Braking Test in the Speed Profile tool: it
# - Routes
A Route no longer waits 50 ms after each internal
Serial and network connections have a new setting
# - Signals / Signal Heads
A MERG SD2 signal head asked for an appearance
# - Signals / Signal Groups
A Signal Group head with both turnouts and sensors
# - Signals / Cab Signals
CBUS Cab Signals can send an aspect for any signal
# - Signals / Simple Signal Logic
Holding or releasing a signal head driven by
# - Throttle
JMRI no longer freezes when a throttle window
Setting a loco's speed "again", or with duplicates
A throttle window can be given momentum: the
# - Turnouts, Lights, Sensors and other elements
With a debounce set, a sensor state the hardware
A locked turnout now stays locked on every system.
A debounced sensor no longer misses a change
Setting a dimmable light's level through its
Sensor Table: Tools > Sensor Activity lists each
New start-up actions Set Unknown Sensors Inactive
Block Table: Values > Name Trains in Occupied
Routes, Signal Mast Logic, Logix, LogixNG and
A sensor that sees a train at one point, such
# - Warrants
A new Warrants preference, Read momentum CVs
# - Web Server
Web panels: a panel showing a sensor as text
The JSON server has a new type, trainRecord:
A JSON client that asks for one bean is no longer
JSON server: a list of turnouts, sensors or other
# - WiThrottle Server
After Stop then Start in the WiThrottle window,
# - Miscellaneous
Tools > Train Tracking > Measurements lists,
The first-time start-up wizard finds its list
In a profile whose connections are all simulators,
A simulated train no longer stops with "The track
Train tracking now warns of a stalled train (told
Train tracking follows trains more reliably:
A new Preferences > Train Tracking tab sets how
Tools > Train Tracking > Set-up Checks now also lists a Block that takes
Tools > Train Tracking > Set-up Checks now also lists a Block's
Tools > Train Tracking > Set-up Checks now lists each
Tools > Train Tracking > Set-up Checks now lists a train
Tools > Train Tracking > Measurements has two more columns.
Tools > Train Tracking > Measurements has two new tabs.
Simulated trains set the Blocks' own occupancy
Simulated trains no longer derail when a turnout
Simulated trains no longer stop at turnouts nobody
Simulated trains no longer jump back in time,
Simulated trains now run on turntables and traversers
Simulated trains: a ghost Block's sensor is left
A CAN Simulation connection can be left out of
With more than one screen, windows that open
The fast clock no longer tells listeners it has
InstanceManager.clearAll() no longer leaves a
Tools > Train Tracking > Set-up Checks now also reports a signal
Tools > Train Tracking > Advice gives advice
Train tracking's Measurements window times how
Tools > Train Tracking > Set-up Checks now also reports a level
Tools > Simulated Layout Faults sets faults on
Train tracking can keep its trains from one session
Tools > Train Tracking > Set-up Checks now also reports a Section's
API: new method Sensor.isPhysicalSensor(), true
API: in AbstractThrottle, setSpeedSetting (both
API: new jmri.jmrit.display.EditHistory, EditState
API: new ActionThrottle and ActionThrottleFunction
API: SystemConnectionMemo.isOutputIntervalKept()
API: Turnout.setLocked(Object holder, int lockouts,
API: jmri.jmrit.display.layoutEditor.SignalMastOffTrackCheck;
API: HelpUtil.NO_BROWSER_PROPERTY (jmri.util.HelpUtil.noBrowser):
API: jmri.jmrit.display.layoutEditor.LevelCrossingBlockCheck;
API: DecoderMomentumUnits, DecoderStoppingCheck
API: jmri.jmrit.simulation.DccPackets; jmri.jmrix.direct.simulator.SimulatorAdapter.MessageListener.
API: TrainCorrections.confirm.
API: TrainRecord.Reason.Rule.RESTORED.
API: jmri.TrackPosition, kept as a bean's properties.
API: TrainTrackingChecks.Kind.STOP_POINT_SHORT_OF_BLOCK.
# 5.19.3
# - New warnings
Dispatcher: the turnouts of a Section allocated
# - Hardware Support / CBUS
CBUS Node Manager: a new option, Options > VLCB
CBUS Reporters can clear their report a chosen
# - Hardware Support / LocoNet
Train tracking and the roster's running time
With a DCS240+ or DCS210+ command station, the
# - New / Updated decoder definitions / ESU
ESU LokSound 5 and LokPilot 5: the German label
# - Dispatcher
New options Keep Off Track Held by Warrants,
Tools > Train Tracking > Set-up Checks no longer
The turnouts a train needs in a Section allocated
Activate New Train offers the Momentum off, Brake
The Dispatcher window no longer shows an error
A turnout held for a train in an allocated Section
A train whose route crosses from one of its Sections
A train that runs on past the end of its Section,
Dispatcher Options has Stop by Speed Profile:
An automatic train that reverses at the end of
With Prevent Deadlock on, a train whose Train
With Prevent Deadlock on, the warning when a
Trains started from scripts at the same moment
When an automatic train starts, a warning is
A train starting in a Block that holds a turnout
With Prevent Deadlock on, the check that trains
A Transit made with Duplicate now has its own
A train stopping by distance (Stop by Distance,
A Section's Transit actions, such as a Load Train
For an automatic train with Reckon Position in
A Max Train Length set longer or shorter than
A train stopping by speed profile that has stood
With Prevent Deadlock, an automatic train is
A train with a Sensor Delay start whose sensor
New option Stop at Stopping Sensors as They First
New option Emergency Stop a Train Its Stopping
New option per train, Apply Brake Function at
# - Layout Editor
With Show Trains from Train Tracking on, a train
The turntable editor has a new setting, Bridge
Looking for the signal head between two Blocks
# - Layout Editor / NX - Entry/Exit Tool
A route set with full interlocking holds its
# - Preferences
In the Train Tracking preferences, the text now
Lists of speed names (Dispatcher's Options, the
# - Roster
The Speed Profiling window has a Time-out for
The Function Labels can now say what a function
A speed profile's change of speed over a distance,
Saving a roster entry after adding or changing
# - Throttle
Train tracking now follows the speed step a loco
# - Turnouts, Lights, Sensors and other elements
Blocks: a new Track tab in the Edit Block window
# - Warrants
New preferences Keep off track held by Dispatcher,
Finding a route on a layout with loops is faster
OBlocks: Import Blocks as Occupancy Blocks, in
An Occupancy Block now changes its occupancy
Import Blocks as Occupancy Blocks now offers
The option Read momentum CVs in the decoder maker's
# - Web Server
Each login to the permission system, from a browser
# - Miscellaneous
Tools > Train Tracking > Set-up Checks now also reports a Block
Set-up Checks can hide findings: select them
A train that runs out of a Block onto track that
Trains are followed again when train tracking
A train detected only in places, such as Head
Train tracking no longer loses a train when the
Train tracking recordings (Tools > Train Tracking
Train tracking's measurements (Tools > Train
Simulated trains: a train on a turntable's bridge
Simulated trains: Place Simulated Train, with
Simulated trains: a loco's decoder now takes
A Block's sensor changed in its Edit Block window,
Train tracking and simulated trains read a decoder's
A train that backs out of a single Block keeps
A train already running when train tracking first
A train stopped by the track in a braking section,
Where a train is within its Block is now worked
With Tools > Train Tracking > Hold Blocks a Train
When the detection of the Block a train's front
API: new jmri.BlockHolders , which says what
API: jmri.BlockPower says whether a Block's track
API: jmri.jmrit.logix.BlockSettingsCheck and
API: SpeedStepMode.quantise(float) ; LocoSpeedSource.Listener.functionChanged()
API: TrainRecordManager.reportLeftDetectedTrack()
API: jmri.jmrit.trainrecord.DetectorDelays ;
API: new jmri.jmrix.ThrottleSpeedLimits , through
API: new jmri.jmrit.roster.FunctionRole .
Installers: a PR's /build-installers build is
Speedometer: After speed matching, a loco's momentum
JMRI no longer reads each tracked loco's roster
Tools > Train Tracking > Advice now lists a train
Simulated Trains: A simulated loco put in a consist
API: TrainTrackingAdvice.getProfileDrift , setProfileDrift
API: DecoderMomentumUnits.secondsPerUnitAsDouble
API: Block.getBrakingClearedBy , setBrakingClearedBy
API: BlockHolders.Kind.TRAIN_MAY_BE_IN ; jmri.jmrit.trainrecord.TrainHolds
"""

if __name__ == "__main__":
    main()
