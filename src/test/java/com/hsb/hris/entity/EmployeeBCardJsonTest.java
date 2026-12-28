package com.hsb.hris.entity;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The Add Employee "Has B Card" tick is sent and read as JSON "bCardYes" (Emp_B_Card_Yes). */
class EmployeeBCardJsonTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void readsBCardYesFromJson() throws Exception {
        Employee yes = mapper.readValue("{\"epfNo\":\"E1\",\"firstName\":\"A\",\"bCardYes\":true}", Employee.class);
        Employee no = mapper.readValue("{\"epfNo\":\"E2\",\"firstName\":\"B\",\"bCardYes\":false}", Employee.class);
        assertEquals(Boolean.TRUE, yes.getbCardYes());
        assertEquals(Boolean.FALSE, no.getbCardYes());
    }

    @Test
    void writesBCardYesToJson() throws Exception {
        Employee e = new Employee();
        e.setEpfNo("E1");
        e.setbCardYes(true);
        String json = mapper.writeValueAsString(e);
        assertTrue(json.contains("\"bCardYes\":true"), json);
    }
}
