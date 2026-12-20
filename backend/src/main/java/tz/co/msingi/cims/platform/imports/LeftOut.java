package tz.co.msingi.cims.platform.imports;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * b424: the students a "bring in" (NACTVET numbers, NACTVET's verified lists) cannot take as they come, grouped by reason in plain words
 * for the screen, with each student's row in the Data import layout so the office can fill in what is missing and import the file.
 */
public final class LeftOut {

    /** One reason and how many students it holds back. */
    public record Reason(String reason, int students) {
    }

    /** One student left out: the row as it would be imported, and why it cannot be. */
    public record Student(String nactvetRegNo, String name, String programme, List<String> reasons, Map<String, String> row) {
    }

    /** What the screen shows: the reasons with their counts, the students, and any whole programmes left out. */
    public record Report(List<Reason> reasons, List<Student> students, List<String> programmes) {
        public int total() {
            return students.size() + programmes.stream().mapToInt(LeftOut::leadingNumber).sum();
        }
    }

    private final List<Student> students = new ArrayList<>();
    private final List<String> programmes = new ArrayList<>();
    private final Map<String, Integer> counts = new LinkedHashMap<>();

    /** A whole programme NACTVET lists that CIMS does not have ("12 students of X: the programme is not in CIMS"). */
    public void programme(String text) {
        programmes.add(text);
        String reason = text.contains("programme is not in CIMS") ? "Programme not in CIMS (or without its NACTVET programme ID)"
                : text.replaceFirst("^\\d+\\s*", "");
        counts.merge(reason.isEmpty() ? text : Character.toUpperCase(reason.charAt(0)) + reason.substring(1), leadingNumber(text), Integer::sum);
    }

    /** A student and the import check's problems, as "field: message". */
    public void student(Map<String, String> row, List<String> problems) {
        List<String> reasons = problems.stream().map(LeftOut::plain).distinct().toList();
        reasons.forEach(r -> counts.merge(r, 1, Integer::sum));
        String name = String.join(" ", java.util.stream.Stream.of(row.get("first_name"), row.get("middle_name"), row.get("surname"))
                .filter(x -> x != null && !x.isBlank()).toList());
        students.add(new Student(row.get("nactvet_reg_no"), name.isEmpty() ? "(no name from NACTVET)" : name, row.get("programme_code"), reasons,
                new LinkedHashMap<>(row)));
    }

    public boolean isEmpty() {
        return students.isEmpty() && programmes.isEmpty();
    }

    public Report report() {
        List<Reason> rs = counts.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).map(e -> new Reason(e.getKey(), e.getValue())).toList();
        return new Report(rs, List.copyOf(students), List.copyOf(programmes));
    }

    /** One line for the top of the screen: "None of the 267 can be brought in as NACTVET gives them: 249 with an unlikely date of birth, …". */
    public String summary(boolean noneBrought) {
        Report r = report();
        String head = noneBrought ? "None of the " + r.total() + " students can be brought in as NACTVET gives them"
                : r.total() + (r.total() == 1 ? " student was" : " students were") + " left out";
        return head + ": " + String.join(", ", r.reasons().stream().limit(4).map(x -> x.students() + " " + x.reason().toLowerCase(Locale.ROOT)).toList())
                + (r.reasons().size() > 4 ? " and other reasons" : "") + ".";
    }

    /** The same lines as before, for callers that still list them as text. */
    public List<String> lines() {
        List<String> out = new ArrayList<>(programmes);
        students.forEach(s -> out.add(s.nactvetRegNo() + " " + s.name() + " (" + String.join("; ", s.reasons()) + ")"));
        return out;
    }

    static String plain(String problem) {
        String p = problem.toLowerCase(Locale.ROOT);
        if (p.startsWith("date_of_birth") && p.contains("not a likely")) return "Date of birth from NACTVET is not likely (under 10 or over 90)";
        if (p.startsWith("date_of_birth") && p.contains("required")) return "No date of birth from NACTVET";
        if (p.startsWith("date_of_birth")) return "Date of birth from NACTVET cannot be read";
        if ((p.startsWith("first_name") || p.startsWith("surname")) && p.contains("required")) return "No name from NACTVET";
        if (p.startsWith("sex")) return "No sex (M/F) from NACTVET";
        if (p.startsWith("programme_code")) return "Programme not in CIMS";
        int colon = problem.indexOf(':');
        return colon < 0 ? problem : problem.substring(0, colon).replace('_', ' ') + ":" + problem.substring(colon + 1);
    }

    private static int leadingNumber(String text) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^(\\d+)").matcher(text);
        return m.find() ? Integer.parseInt(m.group(1)) : 1;
    }
}
