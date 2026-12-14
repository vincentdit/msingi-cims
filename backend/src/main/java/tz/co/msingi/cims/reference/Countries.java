package tz.co.msingi.cims.reference;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * b336: the countries (and territories, b337) an award can come from: Tanzania first, then its neighbours and the region, then the rest in alphabetical order;
 * and the country a name points to (an institution's name often carries its country or city).
 */
public final class Countries {

    private Countries() {
    }

    public static final List<String> ALL = List.of(
            "Tanzania", "Kenya", "Uganda", "Rwanda", "Burundi", "DR Congo", "Zambia", "Malawi", "Mozambique", "Comoros", "South Sudan", "Somalia",
            "Ethiopia", "Afghanistan", "Åland Islands", "Albania", "Algeria", "American Samoa", "Andorra", "Angola", "Anguilla",
            "Antigua and Barbuda", "Argentina", "Armenia", "Aruba", "Australia", "Austria", "Azerbaijan", "Bahamas", "Bahrain", "Bangladesh",
            "Barbados", "Belarus", "Belgium", "Belize", "Benin", "Bermuda", "Bhutan", "Bolivia", "Bonaire, Sint Eustatius and Saba",
            "Bosnia and Herzegovina", "Botswana", "Brazil", "British Virgin Islands", "Brunei", "Bulgaria", "Burkina Faso", "Cambodia", "Cameroon",
            "Canada", "Cape Verde", "Cayman Islands", "Central African Republic", "Chad", "Chile", "China", "Colombia", "Congo (Republic)",
            "Costa Rica", "Croatia", "Cuba", "Curaçao", "Cyprus", "Czech Republic", "Denmark", "Djibouti", "Dominica", "Dominican Republic",
            "Ecuador", "Egypt", "El Salvador", "Equatorial Guinea", "Eritrea", "Estonia", "Eswatini", "Faroe Islands", "Fiji", "Finland", "France",
            "French Guiana", "French Polynesia", "Gabon", "Gambia", "Georgia", "Germany", "Ghana", "Gibraltar", "Greece", "Greenland", "Grenada",
            "Guadeloupe", "Guam", "Guatemala", "Guinea", "Guinea-Bissau", "Guyana", "Haiti", "Honduras", "Hong Kong", "Hungary", "Iceland", "India",
            "Indonesia", "Iran", "Iraq", "Ireland", "Israel", "Italy", "Ivory Coast", "Jamaica", "Japan", "Jordan", "Kazakhstan", "Kiribati",
            "Kosovo", "Kuwait", "Kyrgyzstan", "Laos", "Latvia", "Lebanon", "Lesotho", "Liberia", "Libya", "Liechtenstein", "Lithuania", "Luxembourg",
            "Macao", "Madagascar", "Malaysia", "Maldives", "Mali", "Malta", "Marshall Islands", "Martinique", "Mauritania", "Mauritius", "Mayotte",
            "Mexico", "Micronesia", "Moldova", "Monaco", "Mongolia", "Montenegro", "Montserrat", "Morocco", "Myanmar", "Namibia", "Nauru", "Nepal",
            "Netherlands", "New Caledonia", "New Zealand", "Nicaragua", "Niger", "Nigeria", "Niue", "North Korea", "North Macedonia",
            "Northern Mariana Islands", "Norway", "Oman", "Pakistan", "Palau", "Palestine", "Panama", "Papua New Guinea", "Paraguay", "Peru",
            "Philippines", "Poland", "Portugal", "Puerto Rico", "Qatar", "Réunion", "Romania", "Russia", "Saint Kitts and Nevis", "Saint Lucia",
            "Saint Vincent and the Grenadines", "Samoa", "San Marino", "Sao Tome and Principe", "Saudi Arabia", "Senegal", "Serbia", "Seychelles",
            "Sierra Leone", "Singapore", "Sint Maarten", "Slovakia", "Slovenia", "Solomon Islands", "South Africa", "South Korea", "Spain",
            "Sri Lanka", "Sudan", "Suriname", "Svalbard and Jan Mayen", "Sweden", "Switzerland", "Syria", "Taiwan", "Tajikistan", "Thailand",
            "Timor-Leste", "Togo", "Tonga", "Trinidad and Tobago", "Tunisia", "Turkey", "Turkmenistan", "Turks and Caicos Islands", "Tuvalu",
            "U.S. Virgin Islands", "Ukraine", "United Arab Emirates", "United Kingdom", "United States", "Uruguay", "Uzbekistan", "Vanuatu",
            "Vatican City", "Venezuela", "Vietnam", "Western Sahara", "Yemen", "Zimbabwe");

    /** Words in a name that point to a country besides its own name: cities and older names. */
    private static final Map<String, String> PLACES = Map.ofEntries(
            Map.entry("DAR ES SALAAM", "Tanzania"), Map.entry("DODOMA", "Tanzania"), Map.entry("ARUSHA", "Tanzania"), Map.entry("MWANZA", "Tanzania"),
            Map.entry("MBEYA", "Tanzania"), Map.entry("MOROGORO", "Tanzania"), Map.entry("SONGEA", "Tanzania"), Map.entry("TANGA", "Tanzania"),
            Map.entry("ZANZIBAR", "Tanzania"), Map.entry("MOSHI", "Tanzania"), Map.entry("IRINGA", "Tanzania"), Map.entry("TABORA", "Tanzania"),
            Map.entry("NACTVET", "Tanzania"), Map.entry("NACTE", "Tanzania"), Map.entry("VETA", "Tanzania"), Map.entry("NECTA", "Tanzania"),
            Map.entry("NAIROBI", "Kenya"), Map.entry("MOMBASA", "Kenya"), Map.entry("KISUMU", "Kenya"), Map.entry("NAKURU", "Kenya"), Map.entry("ELDORET", "Kenya"),
            Map.entry("KAMPALA", "Uganda"), Map.entry("MAKERERE", "Uganda"), Map.entry("ENTEBBE", "Uganda"), Map.entry("MBARARA", "Uganda"), Map.entry("GULU", "Uganda"),
            Map.entry("KIGALI", "Rwanda"), Map.entry("BUJUMBURA", "Burundi"), Map.entry("LUSAKA", "Zambia"), Map.entry("LILONGWE", "Malawi"),
            Map.entry("BLANTYRE", "Malawi"), Map.entry("MAPUTO", "Mozambique"), Map.entry("KINSHASA", "DR Congo"), Map.entry("LUBUMBASHI", "DR Congo"),
            Map.entry("ADDIS ABABA", "Ethiopia"), Map.entry("JUBA", "South Sudan"), Map.entry("MOGADISHU", "Somalia"), Map.entry("HARARE", "Zimbabwe"),
            Map.entry("JOHANNESBURG", "South Africa"), Map.entry("CAPE TOWN", "South Africa"), Map.entry("PRETORIA", "South Africa"),
            Map.entry("LONDON", "United Kingdom"), Map.entry("ENGLAND", "United Kingdom"), Map.entry("SCOTLAND", "United Kingdom"), Map.entry("UK", "United Kingdom"),
            Map.entry("USA", "United States"), Map.entry("AMERICA", "United States"), Map.entry("DELHI", "India"), Map.entry("MUMBAI", "India"),
            Map.entry("BEIJING", "China"), Map.entry("DUBAI", "United Arab Emirates"), Map.entry("CAIRO", "Egypt"), Map.entry("ACCRA", "Ghana"),
            Map.entry("LAGOS", "Nigeria"), Map.entry("CONGO", "DR Congo"));

    /** The country as the list spells it (ignoring case), or empty. */
    /** Other names for countries on the list (b337: as the worldwide directory writes them). */
    private static final Map<String, String> ALIASES = Map.ofEntries(
            Map.entry("TURKIYE", "Turkey"),
            Map.entry("TÜRKIYE", "Turkey"),
            Map.entry("CZECHIA", "Czech Republic"),
            Map.entry("DEMOCRATIC REPUBLIC OF THE CONGO", "DR Congo"),
            Map.entry("CÔTE D'IVOIRE", "Ivory Coast"),
            Map.entry("COTE D'IVOIRE", "Ivory Coast"),
            Map.entry("CABO VERDE", "Cape Verde"),
            Map.entry("CONGO", "Congo (Republic)"),
            Map.entry("UNITED STATES OF AMERICA", "United States"),
            Map.entry("UNITED REPUBLIC OF TANZANIA", "Tanzania"),
            Map.entry("HOLY SEE (VATICAN CITY STATE)", "Vatican City"),
            Map.entry("HOLY SEE", "Vatican City"),
            Map.entry("SINT MAARTEN (DUTCH PART)", "Sint Maarten"),
            Map.entry("VIRGIN ISLANDS, BRITISH", "British Virgin Islands"),
            Map.entry("VIRGIN ISLANDS, U.S.", "U.S. Virgin Islands"));

    public static Optional<String> match(String value) {
        if (value == null || value.isBlank()) return Optional.empty();
        String v = value.trim();
        String alias = ALIASES.get(v.toUpperCase(Locale.ROOT));
        if (alias != null) return Optional.of(alias);
        return ALL.stream().filter(c -> c.equalsIgnoreCase(v)).findFirst();
    }

    /** The country a name points to: a country's name in it (the longest first), or a city or body of that country. */
    public static Optional<String> inName(String name) {
        if (name == null || name.isBlank()) return Optional.empty();
        String n = " " + name.toUpperCase(Locale.ROOT).replaceAll("[^A-Z]+", " ") + " ";
        String best = null;
        for (String c : ALL) {
            String k = " " + c.toUpperCase(Locale.ROOT).replaceAll("[^A-Z]+", " ").trim() + " ";
            if (n.contains(k) && (best == null || c.length() > best.length())) best = c;
        }
        if (best != null) return Optional.of(best);
        return PLACES.entrySet().stream().filter(e -> n.contains(" " + e.getKey() + " "))
                .max(java.util.Comparator.comparingInt(e -> e.getKey().length())).map(Map.Entry::getValue);
    }
}
