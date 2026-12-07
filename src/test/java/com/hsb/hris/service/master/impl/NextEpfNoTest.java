package com.hsb.hris.service.master.impl;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** New EPF numbers continue from the highest number of the same business center. */
class NextEpfNoTest {

    private static List<Object[]> employees() {
        List<Object[]> rows = new ArrayList<>();
        rows.add(new Object[] {"91EPF004", "B001"});
        rows.add(new Object[] {"E1013", "B001"});
        rows.add(new Object[] {"E1568", "B001 / ALPHA HOUSEKEEPING SERVICES PVT LTD"});
        rows.add(new Object[] {"E6739", "B002"});
        rows.add(new Object[] {"E6500", "B002/Shinex"});
        return rows;
    }

    @Test
    void alphaContinuesFromItsOwnHighest() {
        assertEquals("E1569", EmployeeServiceImpl.nextEpfNo(employees(), "B001"));
    }

    @Test
    void shinexContinuesFromItsOwnHighest() {
        assertEquals("E6740", EmployeeServiceImpl.nextEpfNo(employees(), "B002"));
        assertEquals("E6740", EmployeeServiceImpl.nextEpfNo(employees(), "B002 / Shinex Facility Management Pvt Ltd"));
    }

    @Test
    void noBusinessCenterUsesHighestOfAll() {
        assertEquals("E6740", EmployeeServiceImpl.nextEpfNo(employees(), null));
        assertEquals("E6740", EmployeeServiceImpl.nextEpfNo(employees(), "ALL"));
    }

    @Test
    void numberUsedInAnotherCenterIsSkipped() {
        List<Object[]> rows = employees();
        rows.add(new Object[] {"E1569", "B002"});   // already taken by a Shinex employee
        assertEquals("E1570", EmployeeServiceImpl.nextEpfNo(rows, "B001"));
    }

    @Test
    void sameNumberInAnotherFormatDoesNotPushTheNumberUp() {
        List<Object[]> rows = employees();
        // Shinex employees saved as 91EPF1569 ... 91EPF2001: different EPF Nos, Alpha still gets E1569
        for (int n = 1569; n <= 2001; n++) rows.add(new Object[] {"91EPF" + n, "B002"});
        assertEquals("E1569", EmployeeServiceImpl.nextEpfNo(rows, "B001"));
    }

    @Test
    void lastEpfNoOfTheBusinessCenterWins() {
        List<Object[]> rows = employees();
        rows.add(new Object[] {"E2001", "B001"});   // a stray high number in Alpha
        assertEquals("E1569", EmployeeServiceImpl.nextEpfNo(rows, "B001", 1568L));
        // Shinex numbers up to 6739 are not in this database yet
        List<Object[]> shinex = new ArrayList<>();
        shinex.add(new Object[] {"91EPF1547", "B002"});
        shinex.add(new Object[] {"E1012", "B002"});
        assertEquals("E6740", EmployeeServiceImpl.nextEpfNo(shinex, "B002", 6739L));
    }

    @Test
    void lastEpfNoStillSkipsAnExistingEpfNo() {
        List<Object[]> rows = employees();
        rows.add(new Object[] {"E1569", "B001"});
        assertEquals("E1570", EmployeeServiceImpl.nextEpfNo(rows, "B001", 1568L));
    }

    @Test
    void newBusinessCenterStartsAtOne() {
        assertEquals("E1", EmployeeServiceImpl.nextEpfNo(employees(), "B003"));
    }
}
