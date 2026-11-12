package tz.co.msingi.cims.platform.pages;

/** A request to a part of CIMS that is turned off for the institution. */
public class PageTurnedOffException extends RuntimeException {

    private final transient PageSwitches.Off off;

    public PageTurnedOffException(PageSwitches.Off off) {
        super(off.label() + " is turned off for this college: " + off.reasonText().toLowerCase(java.util.Locale.ROOT)
                + (off.note() == null ? "" : " (" + off.note() + ")") + ". Contact Msingi to turn it on.");
        this.off = off;
    }

    public PageSwitches.Off off() {
        return off;
    }
}
