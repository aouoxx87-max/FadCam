package com.fadcam.fadrec;
import org.junit.Test;
import static com.fadcam.fadrec.ProjectionLease.Kind.*;
import static org.junit.Assert.*;

public class ProjectionLeaseTest {
    @Test public void rotateConsumeOnlyOnceAndRejectOldCallback(){long[] now={0};var l=new ProjectionLease(()->now[0]);String id=l.reserve(CAST);assertNotNull(id);assertNull(l.reserve(RECORD));assertTrue(l.waiting(id,CAST));assertTrue(l.post(id,CAST));l.cancelWait(id);assertTrue(l.consume(id,CAST));assertFalse(l.consume(id,CAST));assertFalse(l.startRemote(this));l.release(id);String next=l.reserve(PREVIEW);assertNotNull(next);l.release(id);assertTrue(l.waiting(next,PREVIEW));assertFalse(l.post(id,CAST));}
    @Test public void noResurrectionAfterTimeoutOrDeath(){long[] now={0};var first=new ProjectionLease(()->now[0]);String old=first.reserve(CAST);assertTrue(first.post(old,CAST));now[0]=10000;assertFalse(first.consume(old,CAST));String next=first.reserve(RECORD);assertNotNull(next);var afterDeath=new ProjectionLease(()->now[0]);assertFalse(afterDeath.post(next,RECORD));assertFalse(afterDeath.consume(old,CAST));}
    @Test public void remoteAndRecordPreserveLegacyModeButNeverCast(){var l=new ProjectionLease(()->0);Object remote=new Object();assertTrue(l.startRemote(remote));assertNull(l.reserve(CAST));String id=l.reserve(RECORD);assertNotNull(id);l.release(id);l.stopRemote(new Object());assertNull(l.reserve(CAST));l.stopRemote(remote);assertNotNull(l.reserve(CAST));assertFalse(l.startRemote(remote));}
}
