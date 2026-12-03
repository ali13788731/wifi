package com.example.netspeed

import com.example.netspeed.core.trial.QuotaLedger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuotaLedgerTest {
    private val limit = 500L * 1024 * 1024
    private val maxUnsynced = 8L * 1024 * 1024

    private fun ledger(): QuotaLedger = QuotaLedger(limit, maxUnsynced)

    @Test fun neverCountsPastTheLimit() {
        val l = ledger()
        l.setUsed(limit - 10)
        assertEquals(10L, l.charge(100))
        assertEquals(limit, l.used())
        assertEquals(0L, l.charge(1))
        assertEquals(limit, l.used())
        assertTrue(l.exhausted)
    }

    @Test fun trialNeedsASyncedCloud() {
        val l = ledger()
        assertFalse(l.trialActive())
        l.synced = true
        l.setPushed(0)
        assertTrue(l.trialActive())
        l.setUsed(limit)
        assertFalse(l.trialActive())
    }

    @Test fun stopsWhenTheCloudIsTooFarBehind() {
        val l = ledger()
        l.synced = true
        l.setPushed(0)
        l.charge(maxUnsynced - 1)
        assertTrue(l.trialActive())
        l.charge(2)
        assertFalse(l.trialActive())
        l.markPushed(l.used())
        assertTrue(l.trialActive())
    }

    @Test fun pushIsNeededOnlyForNewBytes() {
        val l = ledger()
        l.synced = true
        l.setPushed(0)
        assertFalse(l.needsPush(true))
        l.charge(5)
        assertTrue(l.needsPush(false))
        l.markPushed(5)
        assertFalse(l.needsPush(true))
        l.markPushed(3)              // an older confirmation never moves it back
        assertEquals(5L, l.pushed())
    }

    @Test fun cloudRecordRoundTripsAndRejectsEdits() {
        val l = ledger()
        l.setUsed(123456789)
        val rec = l.record("acct-1")
        assertEquals(123456789L, l.parse("acct-1", rec))
        // another account cannot reuse the record
        assertEquals(limit, l.parse("acct-2", rec))
        // a hand-edited number counts as fully used
        assertEquals(limit, l.parse("acct-1", rec.replace("|123456789|", "|1|")))
        assertEquals(limit, l.parse("acct-1", "garbage"))
    }
}
