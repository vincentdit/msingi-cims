package tz.co.msingi.cims.finance.sage.one;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Sage One for development and tests (b413): one company with a small chart of accounts, two bank accounts and two tax types. Any user
 * name signs in except "wrong", which is refused. What is saved is kept in memory, so a test can see exactly what CIMS sent.
 */
@Component
@ConditionalOnProperty(prefix = "cims.sage-one", name = "mode", havingValue = "simulated", matchIfMissing = true)
public class SimulatedSageOneGateway implements SageOneGateway {

    public record Saved(String type, long id, Object body) {
    }

    private final AtomicLong ids = new AtomicLong(5000);
    private final Map<Long, List<Named>> customers = new ConcurrentHashMap<>();
    public final List<Saved> saved = new CopyOnWriteArrayList<>();
    /** Set by a test: the next save of this type fails as if Sage One refused it or did not answer. */
    public volatile String failNext;

    @Override
    public boolean isSimulated() {
        return true;
    }

    private static void check(Login l) {
        if ("wrong".equals(l.username())) throw new Refused("Sage One did not accept the user name and password (or the API key)");
    }

    @Override
    public List<Named> companies(Login login) {
        check(login);
        return List.of(new Named(77001, "Demo College (Sage One)"));
    }

    @Override
    public List<Named> accounts(Login login) {
        check(login);
        return List.of(new Named(901, "Tuition fees"), new Named(902, "Other fees"), new Named(903, "Bursaries and waivers"),
                new Named(904, "Bad debts"), new Named(905, "Debtors control"));
    }

    @Override
    public List<Named> bankAccounts(Login login) {
        check(login);
        return List.of(new Named(801, "CRDB collection account"), new Named(802, "NMB account"));
    }

    @Override
    public List<Named> taxTypes(Login login) {
        check(login);
        return List.of(new Named(11, "Exempt"), new Named(12, "Standard rate 18%"));
    }

    @Override
    public List<Named> customers(Login login) {
        check(login);
        return new ArrayList<>(customers.getOrDefault(login.companyId(), List.of()));
    }

    @Override
    public long saveCustomer(Login login, String name, String mobile, String email) {
        check(login);
        long id = ids.incrementAndGet();
        customers.computeIfAbsent(login.companyId(), k -> new CopyOnWriteArrayList<>()).add(new Named(id, name));
        saved.add(new Saved("CUSTOMER", id, name));
        return id;
    }

    @Override
    public long saveInvoice(Login login, Document d) {
        return save(login, "INVOICE", d);
    }

    @Override
    public long saveCreditNote(Login login, Document d) {
        return save(login, "CREDIT_NOTE", d);
    }

    @Override
    public long saveReceipt(Login login, Receipt r) {
        return save(login, "RECEIPT", r);
    }

    private long save(Login login, String type, Object body) {
        check(login);
        String f = failNext;
        if (type.equals(f)) {
            failNext = null;
            throw new Refused("Simulated refusal of a " + type.toLowerCase());
        }
        if (("UNREACHABLE_" + type).equals(f)) {
            failNext = null;
            throw new Unreachable("Simulated: no answer", null);
        }
        long id = ids.incrementAndGet();
        saved.add(new Saved(type, id, body));
        return id;
    }
}
