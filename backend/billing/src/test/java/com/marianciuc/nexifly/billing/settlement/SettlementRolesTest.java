package com.marianciuc.nexifly.billing.settlement;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.marianciuc.nexifly.billing.direct.DirectInvoiceRoles;
import org.junit.jupiter.api.Test;

class SettlementRolesTest {

    static Set<String> roles(String expression) {
        Set<String> out = new HashSet<>();
        Matcher m = Pattern.compile("'([A-Z_]+)'").matcher(expression);
        while (m.find()) {
            out.add(m.group(1));
        }
        return out;
    }

    @Test
    void roleNameSetsMatchTheExpressions() {
        assertThat(roles(SettlementRoles.READ)).isEqualTo(SettlementRoles.READ_ROLES);
        assertThat(roles(SettlementRoles.OPERATE)).isEqualTo(SettlementRoles.OPERATE_ROLES);
        assertThat(roles(SettlementRoles.MANAGE)).isEqualTo(SettlementRoles.MANAGE_ROLES);
        assertThat(roles(SettlementRoles.REOPEN)).isEqualTo(SettlementRoles.REOPEN_ROLES);
        assertThat(roles(SettlementRoles.AUDIT)).isEqualTo(SettlementRoles.AUDIT_ROLES);
        assertThat(roles(SettlementRoles.PAYABLES_READ)).containsAll(SettlementRoles.READ_ROLES).contains("PURCHASER");
        assertThat(roles(SettlementRoles.PAYABLES)).isEqualTo(SettlementRoles.PAYABLES_ROLES);
        assertThat(roles(SettlementRoles.PAYABLES)).doesNotContain("SALES_MANAGER").contains("PURCHASER");
        assertThat(SettlementRoles.READ_ROLES).doesNotContain("WAREHOUSE_OPERATOR", "PURCHASER");
    }

    @Test
    void invoiceAllocationsReadEqualsDirectInvoiceRead() {
        assertThat(SettlementRoles.INVOICE_ALLOCATIONS_READ).isEqualTo(DirectInvoiceRoles.READ);
    }

    @Test
    void issuersMayOperateCash() {
        assertThat(SettlementRoles.OPERATE_ROLES).containsAll(roles(DirectInvoiceRoles.ISSUE));
    }
}
