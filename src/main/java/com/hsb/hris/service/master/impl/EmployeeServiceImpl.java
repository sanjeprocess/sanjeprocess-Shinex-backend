package com.hsb.hris.service.master.impl;

import com.hsb.hris.entity.Employee;
import com.hsb.hris.repository.EmployeeRepository;
import com.hsb.hris.service.master.EmployeeService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;

@Service
public class EmployeeServiceImpl implements EmployeeService {

    private static final Logger log = LoggerFactory.getLogger(EmployeeServiceImpl.class);

    private final EmployeeRepository repo;
    private final JdbcTemplate jdbc;

    public EmployeeServiceImpl(EmployeeRepository repo, JdbcTemplate jdbc) {
        this.repo = repo;
        this.jdbc = jdbc;
    }

    @Override
    public List<Employee> findAll() { return repo.findAll(); }

    @Override
    public Optional<Employee> findById(String id) { return repo.findById(id); }

    @Override
    public Employee save(Employee e) { return repo.save(e); }

    @Override
    public void deleteById(String id) { repo.deleteById(id); }

    @Override
    public List<Employee> findByBusinessCenter(String bc) {
        if (bc == null || bc.trim().isEmpty() || "ALL".equalsIgnoreCase(bc.trim())) {
            return repo.findAll();
        }
        return repo.findByBusinessCenterSmart(bc.trim());
    }

    @Override
    public String getNextEpfNo(String bc) {
        return nextEpfNo(repo.findAllEpfNosWithCenter(), bc, lastEpfNo(bc));
    }

    // The business center's "Last EPF No" (TBL_M_Company.Last_EPF_No), or null when it is not set
    private Long lastEpfNo(String bc) {
        String center = centerCode(bc);
        if (center.isEmpty() || "ALL".equals(center)) return null;
        try {
            List<Long> values = jdbc.queryForList(
                    "SELECT Last_EPF_No FROM dbo.TBL_M_Company WHERE UPPER(LTRIM(RTRIM(Company_ID))) = ? AND Last_EPF_No IS NOT NULL",
                    Long.class, center);
            return values.isEmpty() ? null : values.get(0);
        } catch (Exception ex) {
            log.warn("Last EPF No of {} could not be read: {}", center, ex.getMessage());
            return null;
        }
    }

    /** A new employee's EPF number moves the business center's Last EPF No up (never down). */
    @Override
    public void recordNewEpf(Employee e) {
        if (e == null || e.getEpfNo() == null) return;
        String center = centerCode(e.getBusinessCenter());
        long number = epfNumber(e.getEpfNo());
        if (center.isEmpty() || number < 0) return;
        try {
            jdbc.update("UPDATE dbo.TBL_M_Company SET Last_EPF_No = ? WHERE UPPER(LTRIM(RTRIM(Company_ID))) = ? "
                    + "AND Last_EPF_No IS NOT NULL AND Last_EPF_No < ?", number, center, number);
        } catch (Exception ex) {
            log.warn("Last EPF No of {} could not be updated: {}", center, ex.getMessage());
        }
    }

    static String nextEpfNo(List<Object[]> epfsWithCenter, String bc) {
        return nextEpfNo(epfsWithCenter, bc, null);
    }

    /**
     * EPF numbers are "E" + the next number after the highest in use in the same business center
     * (ALPHA E1568 -> E1569, Shinex E6739 -> E6740). With no business center, the highest of all.
     * Only the exact same EPF No (e.g. "E1569") counts as taken, so a new number is never a duplicate;
     * another company's "91EPF1569" is a different EPF No and does not push the number up.
     * Older "91EPF005" / "EPF005" numbers are read by their digits only.
     */
    static String nextEpfNo(List<Object[]> epfsWithCenter, String bc, Long lastEpfNo) {
        String center = centerCode(bc);
        boolean perCenter = !center.isEmpty() && !"ALL".equals(center);
        long maxNum = 0;
        java.util.Set<String> taken = new java.util.HashSet<>();

        for (Object[] row : epfsWithCenter) {
            if (row == null || row.length == 0 || row[0] == null) continue;
            String epf = String.valueOf(row[0]).trim().toUpperCase();
            taken.add(epf);
            long val = epfNumber(epf);
            if (val < 0) continue;
            String rowCenter = row.length > 1 && row[1] != null ? centerCode(String.valueOf(row[1])) : "";
            if (!perCenter || center.equals(rowCenter)) maxNum = Math.max(maxNum, val);
        }

        // The business center's Last EPF No, when set, is the number to continue from
        long next = (lastEpfNo != null ? lastEpfNo : maxNum) + 1;
        while (taken.contains("E" + next)) next++;
        return "E" + next;
    }

    // The number in an EPF No, or -1 when it has none
    private static long epfNumber(String raw) {
        String epf = raw.trim().toUpperCase();
        String numPart;
        if (epf.startsWith("91EPF")) numPart = epf.substring(5).trim();
        else if (epf.startsWith("EPF")) numPart = epf.substring(3).trim();
        else numPart = epf.replaceAll("\\D", "");
        if (numPart.isEmpty()) return -1;
        try {
            return Long.parseLong(numPart);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    // "B001", "B001 / ALPHA ...", "B001/..." -> "B001"
    private static String centerCode(String value) {
        if (value == null) return "";
        String v = value.trim().toUpperCase();
        int cut = v.indexOf('/');
        if (cut >= 0) v = v.substring(0, cut);
        cut = v.indexOf(' ');
        if (cut >= 0) v = v.substring(0, cut);
        return v.trim();
    }
}
