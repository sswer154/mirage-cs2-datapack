package com.sandrone.cs2ai;

import net.minecraft.core.Direction;
import org.junit.BeforeClass;
import org.junit.Test;

/** JUnit 4 entry points for the same checks run by the standalone JavaExec regression suite. */
public final class RaidDoorTest {
    @BeforeClass public static void registry() { RaidDoorRegression.bootstrap(); }

    @Test public void north() { RaidDoorRegression.hinges(Direction.NORTH, Direction.EAST, Direction.WEST); }
    @Test public void east()  { RaidDoorRegression.hinges(Direction.EAST, Direction.SOUTH, Direction.NORTH); }
    @Test public void south() { RaidDoorRegression.hinges(Direction.SOUTH, Direction.WEST, Direction.EAST); }
    @Test public void west()  { RaidDoorRegression.hinges(Direction.WEST, Direction.NORTH, Direction.SOUTH); }
    @Test public void materialsAndLockedMessage() { RaidDoorRegression.materials(); }
    @Test public void openInSixteenTicks() throws Exception { RaidDoorRegression.timing(false); }
    @Test public void closeInTwelveTicks() throws Exception { RaidDoorRegression.timing(true); }
    @Test public void interruptions() throws Exception { RaidDoorRegression.interruption(); }
    @Test public void resourcePrecedence() { RaidDoorRegression.manifests(); }
    @Test public void replayJournal() throws Exception { RaidDoorRegression.recovery(); }
    @Test public void failedWrites() { RaidDoorRegression.failedCheckpoint(); }
}
