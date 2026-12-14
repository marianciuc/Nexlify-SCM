package com.marianciuc.nexifly.users;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.users.domain.AppUser;
import com.marianciuc.nexifly.users.domain.Repositories.AppUserRepository;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/** Registers fresh warehouse-only companies (START plan, one founder seat) for plan/limit integration tests. */
public final class PlanTestCompanies {

    private static final AtomicLong SEQ = new AtomicLong(System.nanoTime() % 100_000_000L);

    private PlanTestCompanies() {
    }

    /** A registered company and its founder (COMPANY_ADMIN, status INVITED = one taken seat). */
    public record Company(UUID id, UUID founderId) {

        public String adminBearer() {
            return TestJwts.bearer(founderId.toString(), id.toString(), "COMPANY_ADMIN,WAREHOUSE_SUPERVISOR", "");
        }

        public String memberBearer() {
            return TestJwts.bearer(founderId.toString(), id.toString(), "WAREHOUSE_SUPERVISOR", "");
        }
    }

    /** A unique, checksum-valid NIP (weights 6 5 7 2 3 4 5 6 7, mod 11), avoiding the mock registry's special endings. */
    private static String nextNip() {
        while (true) {
            String base = "%09d".formatted(SEQ.incrementAndGet() % 1_000_000_000L);
            int[] w = {6, 5, 7, 2, 3, 4, 5, 6, 7};
            int sum = 0;
            for (int i = 0; i < 9; i++) {
                sum += (base.charAt(i) - '0') * w[i];
            }
            int check = sum % 11;
            String nip = base + check;
            if (check != 10 && !nip.endsWith("13") && !nip.endsWith("77")) {
                return nip;
            }
        }
    }

    public static Company register(MockMvc mvc, AppUserRepository users) throws Exception {
        String nip = nextNip();
        String email = "founder" + nip + "@plan-test.pl";
        String body = """
                {"name":"Firma %s","tax_id":"%s","email":"%s","address":{"street":"ul. Nowa 1, 00-950 Warszawa"},
                 "admin":{"name":"Ala Nowa","phone":"+48 600"},"capabilities":[]}""".formatted(nip, nip, email);
        mvc.perform(post("/api/v1/companies/register").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().is2xxSuccessful());
        AppUser founder = users.findByEmailIgnoreCase(email).orElseThrow();
        return new Company(founder.getCompanyId(), founder.getId());
    }
}
