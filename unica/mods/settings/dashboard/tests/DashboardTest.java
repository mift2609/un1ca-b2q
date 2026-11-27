// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.unica.dashboard;

/** Host-side checks for the pure parsing used by the daily OTA check. */
public final class DashboardTest {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        check("eb8635ef".equals(Dash.commit("OneUI9.0_3.2.1_UnOfficial_by_Rezoss-eb8635ef-dirty (Paradigm)")),
                "commit from dirty version");
        check("9bdbf6e9".equals(Dash.commit("3.2.1-9bdbf6e9")), "commit from plain version");
        check(Dash.commit("3.2.1 (Paradigm)") == null, "no commit");

        String page = "<div class=\"flip-entry-title\">OTA_111026-181216_9bdbf6e9-d8f7e810_UN1CA_OneUI9_Rezoss.zip</div>"
                + "<div class=\"flip-entry-title\">OTA_201126-090000_eb8635ef-11111111_UN1CA_OneUI9_Rezoss.zip</div>"
                + "<div class=\"flip-entry-title\">OTA_251126-120000_eb8635ef-22222222_UN1CA_OneUI9_Rezoss.zip</div>"
                + "<div class=\"flip-entry-title\">261126-100000_33333333_OneUI9.0-firmware_UN1CA-3.2.2_Rezoss_dm3q.zip</div>";
        String[] match = Checks.pick(page, "eb8635ef");
        check(match != null && "22222222".equals(match[1]), "newest OTA for base commit");
        check(match[0].startsWith("OTA_251126-120000_"), "file name kept");
        check(Checks.pick(page, "d8f7e810") == null, "no OTA from current commit");
        check(Checks.pick(page, "9bdbf6e9a1b2") != null, "longer local commit still matches");
        check(!Checks.sameCommit("abc", "abcdef0"), "short ids never match");
        check(Checks.sortKey("010127", "000000") > Checks.sortKey("311226", "235959"), "year sorts first");
        System.out.println("DashboardTest: OK");
    }
}
