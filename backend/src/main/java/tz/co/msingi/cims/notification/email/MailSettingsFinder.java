package tz.co.msingi.cims.notification.email;

import org.springframework.stereotype.Service;

import javax.naming.directory.Attribute;
import javax.naming.directory.InitialDirContext;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.*;

/**
 * b288: the outgoing mail (SMTP) settings for an address, found the way a mail program does: the domain's mail servers (MX) tell
 * the provider (Hostinger, Google, Microsoft, Zoho, cPanel hosting, …), which gives its SMTP host; each candidate is then tried from
 * this server on 465 (SSL) and 587 (STARTTLS), so the college sees which one CIMS can actually reach. Nothing is sent or signed in.
 */
@lombok.extern.slf4j.Slf4j
@Service
public class MailSettingsFinder {

    public record Candidate(String host, int port, String security, boolean reachable, String why) {
    }

    public record Found(String domain, List<String> mailServers, String provider, List<Candidate> candidates, String advice) {
    }

    /** A provider's outgoing server, recognised from the domain's MX hosts. */
    record Provider(String name, String smtpHost) {
    }

    private static final int CONNECT_MS = 4000;

    public Found find(String email) {
        String domain = domainOf(email);
        List<String> mx = mx(domain);
        Provider p = provider(mx);
        List<Candidate> out = new ArrayList<>();
        for (String host : candidates(domain, mx, p)) {
            for (int[] ps : new int[][]{{465, 0}, {587, 1}}) {
                boolean ok = reachable(host, ps[0]);
                out.add(new Candidate(host, ps[0], ps[1] == 0 ? "SSL" : "STARTTLS", ok,
                        ok ? "answers from the CIMS server" : "no answer from the CIMS server on this port"));
            }
        }
        Candidate best = out.stream().filter(Candidate::reachable).findFirst().orElse(null);
        String advice = best == null
                ? "None of these answered from the CIMS server. Ask the e-mail provider or IT office for the outgoing (SMTP) server, and whether it"
                  + " accepts sending from a server elsewhere."
                : "Use " + best.host() + " with " + (best.security().equals("SSL") ? "SSL/TLS on port 465" : "STARTTLS on port 587")
                  + ", the full address as the user name and that mailbox's password, then send a test.";
        return new Found(domain, mx, p == null ? null : p.name(), out, advice);
    }

    static String domainOf(String email) {
        String e = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
        int at = e.lastIndexOf('@');
        String d = at >= 0 ? e.substring(at + 1) : e;
        if (!d.matches("[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+")) {
            throw new tz.co.msingi.cims.common.exception.BusinessRuleException("EMAIL_INVALID", "Enter the e-mail address to send from, e.g. registry@college.ac.tz");
        }
        return d;
    }

    /** The provider behind the MX hosts, when it is one whose outgoing server is known. */
    static Provider provider(List<String> mx) {
        for (String h : mx) {
            String m = h.toLowerCase(Locale.ROOT);
            if (m.endsWith("hostinger.com")) return new Provider("Hostinger", "smtp.hostinger.com");
            if (m.endsWith("google.com") || m.endsWith("googlemail.com")) return new Provider("Google Workspace", "smtp.gmail.com");
            if (m.endsWith("outlook.com") || m.endsWith("protection.outlook.com")) return new Provider("Microsoft 365", "smtp.office365.com");
            if (m.endsWith("zoho.com") || m.endsWith("zoho.eu")) return new Provider("Zoho Mail", "smtp.zoho.com");
            if (m.endsWith("titan.email")) return new Provider("Titan", "smtp.titan.email");
            if (m.endsWith("yandex.net") || m.endsWith("yandex.ru")) return new Provider("Yandex", "smtp.yandex.com");
            if (m.endsWith("secureserver.net")) return new Provider("GoDaddy", "smtpout.secureserver.net");
            if (m.endsWith("mailgun.org")) return new Provider("Mailgun", "smtp.mailgun.org");
        }
        return null;
    }

    /** The hosts to try: the provider's own, else the usual names on the domain and the MX hosts themselves (cPanel hosting). */
    static List<String> candidates(String domain, List<String> mx, Provider p) {
        LinkedHashSet<String> hosts = new LinkedHashSet<>();
        if (p != null) hosts.add(p.smtpHost());
        else {
            hosts.add("mail." + domain);
            hosts.add("smtp." + domain);
            hosts.addAll(mx);
        }
        return hosts.stream().limit(4).toList();
    }

    List<String> mx(String domain) {
        try {
            var env = new Hashtable<String, String>();
            env.put("java.naming.factory.initial", "com.sun.jndi.dns.DnsContextFactory");
            env.put("com.sun.jndi.dns.timeout.initial", "3000");
            env.put("com.sun.jndi.dns.timeout.retries", "1");
            Attribute a = new InitialDirContext(env).getAttributes(domain, new String[]{"MX"}).get("MX");
            if (a == null) return List.of();
            List<String[]> rows = new ArrayList<>();
            for (int i = 0; i < a.size(); i++) {
                String[] parts = String.valueOf(a.get(i)).trim().split("\\s+");
                if (parts.length == 2) rows.add(parts);
            }
            rows.sort(Comparator.comparingInt(r -> Integer.parseInt(r[0])));
            return rows.stream().map(r -> r[1].endsWith(".") ? r[1].substring(0, r[1].length() - 1) : r[1]).distinct().toList();
        } catch (Exception e) {
            log.debug("DNS lookup for mail server settings failed: {}", e.toString());   // b408 (R-13)
            return List.of();
        }
    }

    boolean reachable(String host, int port) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(host, port), CONNECT_MS);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
