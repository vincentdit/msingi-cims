package tz.co.msingi.cims.integration.log;

import org.aopalliance.intercept.MethodInterceptor;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.stereotype.Component;
import tz.co.msingi.cims.finance.gepg.GepgGateway;
import tz.co.msingi.cims.integration.log.IntegrationCallRecorder.Outcome;
import tz.co.msingi.cims.integration.log.IntegrationCallRecorder.ExternalSystem;
import tz.co.msingi.cims.integration.nactvet.NactvetAwardClient;
import tz.co.msingi.cims.integration.nactvet.NactvetGateway;
import tz.co.msingi.cims.integration.necta.NectaClient;
import tz.co.msingi.cims.notification.SmsGateway;

import java.util.Collection;
import java.util.Optional;

/**
 * Wraps the ports to outside systems so every call is logged with its outcome and duration (integration health, and the
 * auditor's integration log). Works the same for the live and the simulated adapters; the mode is taken from the adapter.
 * Only references are logged (an index number, a bill id, a masked phone number), never what was sent or received.
 */
@lombok.extern.slf4j.Slf4j
@Component
public class IntegrationLoggingPostProcessor implements BeanPostProcessor {

    private final ObjectProvider<IntegrationCallRecorder> recorder;

    public IntegrationLoggingPostProcessor(ObjectProvider<IntegrationCallRecorder> recorder) {
        this.recorder = recorder;
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) {
        Class<?> type = AopUtils.getTargetClass(bean);
        if (NectaClient.class.isAssignableFrom(type)) return wrap(bean, NectaClient.class, ExternalSystem.NECTA);
        if (NactvetGateway.class.isAssignableFrom(type)) return wrap(bean, NactvetGateway.class, ExternalSystem.NACTVET);
        if (NactvetAwardClient.class.isAssignableFrom(type)) return wrap(bean, NactvetAwardClient.class, ExternalSystem.NACTVET_AWARDS);
        if (tz.co.msingi.cims.integration.nactvet.NactvetCatalogueClient.class.isAssignableFrom(type))
            return wrap(bean, tz.co.msingi.cims.integration.nactvet.NactvetCatalogueClient.class, ExternalSystem.NACTVET_CATALOGUE);
        if (tz.co.msingi.cims.integration.nactvet.NactvetCurriculumClient.class.isAssignableFrom(type))
            return wrap(bean, tz.co.msingi.cims.integration.nactvet.NactvetCurriculumClient.class, ExternalSystem.NACTVET_CURRICULUM);
        if (tz.co.msingi.cims.integration.nactvet.NactvetMarksClient.class.isAssignableFrom(type))
            return wrap(bean, tz.co.msingi.cims.integration.nactvet.NactvetMarksClient.class, ExternalSystem.NACTVET_MARKS);
        if (tz.co.msingi.cims.integration.nactvet.NactvetEnrolmentClient.class.isAssignableFrom(type))
            return wrap(bean, tz.co.msingi.cims.integration.nactvet.NactvetEnrolmentClient.class, ExternalSystem.NACTVET_ENROLMENT);
        if (tz.co.msingi.cims.integration.nactvet.NactvetStudentClient.class.isAssignableFrom(type))
            return wrap(bean, tz.co.msingi.cims.integration.nactvet.NactvetStudentClient.class, ExternalSystem.NACTVET_STUDENTS);
        if (GepgGateway.class.isAssignableFrom(type)) return wrap(bean, GepgGateway.class, ExternalSystem.GEPG);
        if (tz.co.msingi.cims.integration.nactvet.NactvetExamsClient.class.isAssignableFrom(type))
            return wrap(bean, tz.co.msingi.cims.integration.nactvet.NactvetExamsClient.class, ExternalSystem.NACTVET_SUBMISSION);
        if (tz.co.msingi.cims.integration.nactvet.NactvetSubmissionClient.class.isAssignableFrom(type))
            return wrap(bean, tz.co.msingi.cims.integration.nactvet.NactvetSubmissionClient.class, ExternalSystem.NACTVET_SUBMISSION);
        if (tz.co.msingi.cims.integration.heslb.HeslbClient.class.isAssignableFrom(type))
            return wrap(bean, tz.co.msingi.cims.integration.heslb.HeslbClient.class, ExternalSystem.HESLB);
        if (tz.co.msingi.cims.integration.nida.NidaClient.class.isAssignableFrom(type))
            return wrap(bean, tz.co.msingi.cims.integration.nida.NidaClient.class, ExternalSystem.NIDA);
        if (tz.co.msingi.cims.integration.muse.MuseClient.class.isAssignableFrom(type))
            return wrap(bean, tz.co.msingi.cims.integration.muse.MuseClient.class, ExternalSystem.MUSE);
        if (tz.co.msingi.cims.integration.tamisemi.TamisemiClient.class.isAssignableFrom(type))
            return wrap(bean, tz.co.msingi.cims.integration.tamisemi.TamisemiClient.class, ExternalSystem.TAMISEMI);
        if (tz.co.msingi.cims.integration.nhif.NhifClient.class.isAssignableFrom(type))
            return wrap(bean, tz.co.msingi.cims.integration.nhif.NhifClient.class, ExternalSystem.NHIF);
        if (SmsGateway.class.isAssignableFrom(type)) return wrap(bean, SmsGateway.class, ExternalSystem.SMS);
        return bean;
    }

    private Object wrap(Object bean, Class<?> port, ExternalSystem system) {
        boolean live = !AopUtils.getTargetClass(bean).getSimpleName().startsWith("Simulated");
        ProxyFactory pf = new ProxyFactory(bean);
        pf.addInterface(port);
        pf.addAdvice((MethodInterceptor) inv -> {
            if (inv.getMethod().getDeclaringClass() == Object.class) return inv.proceed();
            String op = inv.getMethod().getName();
            String ref = reference(system, op, inv.getArguments());
            long start = System.nanoTime();
            try {
                Object result = inv.proceed();
                long ms = (System.nanoTime() - start) / 1_000_000;
                String failure = failure(result);
                recorder.getObject().record(system, op, false, live, failure == null ? Outcome.SUCCESS : Outcome.FAILURE, ms, ref,
                        failure != null ? failure : detail(result));
                return result;
            } catch (Throwable t) {
                long ms = (System.nanoTime() - start) / 1_000_000;
                recorder.getObject().record(system, op, false, live, Outcome.FAILURE, ms, ref,
                        t.getClass().getSimpleName() + (t.getMessage() == null ? "" : ": " + t.getMessage()));
                throw t;
            }
        });
        return pf.getProxy();
    }

    /** A call that returned but was refused by the other side. */
    private static String failure(Object result) {
        if (result instanceof tz.co.msingi.cims.integration.nactvet.NactvetExamsClient.Answer a && !a.accepted()) return a.code() + " " + a.message();
        if (result instanceof SmsGateway.Result r && !r.accepted()) return r.error() == null ? "Not accepted by the SMS gateway" : r.error();
        if (result instanceof GepgGateway.ControlNumberResponse r && !r.issued() && r.errorMessage() != null) return r.errorMessage();
        if (result instanceof tz.co.msingi.cims.integration.muse.MuseClient.PostResult r && !"POSTED".equals(r.status())) return r.status() + ": " + r.message();
        if (result instanceof tz.co.msingi.cims.integration.nhif.NhifClient.BulkResult r && r.succeeded() == 0 && !r.fullSuccess()) {
            return "None taken: " + r.failed().get(0).reason();
        }
        return null;
    }

    private static String detail(Object result) {
        if (result instanceof Optional<?> o && o.isEmpty()) return "No record found";
        if (result instanceof GepgGateway.ControlNumberResponse r && !r.issued()) return "Control number pending";
        if (result instanceof Collection<?> c) return c.size() + (c.size() == 1 ? " result" : " results");
        if (result instanceof Boolean b) return b ? "Confirmed" : "Not confirmed";
        if (result instanceof tz.co.msingi.cims.integration.nactvet.NactvetCurriculumClient.Semester r)
            return r.modules().size() + " modules" + (r.curriculumCode() == null ? "" : " · " + r.curriculumCode());
        if (result instanceof tz.co.msingi.cims.integration.nactvet.NactvetStudentClient.Answer r) return r.code() + " · " + r.message();
        if (result instanceof tz.co.msingi.cims.integration.nactvet.NactvetStudentClient.Gpa r)
            return r.found() ? "GPA " + r.semesterOneGpa() + " / " + r.semesterTwoGpa() : String.valueOf(r.message());
        if (result instanceof tz.co.msingi.cims.integration.tamisemi.TamisemiClient.Page r)
            return "page " + r.pageNumber() + " of " + r.totalPages() + " · " + r.students().size() + " students";
        if (result instanceof tz.co.msingi.cims.integration.nactvet.NactvetEnrolmentClient.Page r)
            return "page " + r.pageNumber() + " of " + r.totalPages() + " · " + r.students().size() + " students";
        if (result instanceof tz.co.msingi.cims.integration.nactvet.NactvetMarksClient.Answer r)
            return r.rows().size() + (r.rows().size() == 1 ? " module" : " modules");
        if (result instanceof tz.co.msingi.cims.integration.nida.NidaClient.Result r) return "NIN " + r.status();
        if (result instanceof tz.co.msingi.cims.integration.muse.MuseClient.PostResult r) return "Posted as " + r.museRef();
        if (result instanceof tz.co.msingi.cims.integration.heslb.HeslbClient.SubmissionResult r) return r.accepted() + " of " + r.received() + " accepted";
        if (result instanceof tz.co.msingi.cims.integration.nhif.NhifClient.CardCheck r) return r.error() != null ? "Card unknown" : "Card " + r.remarks();
        if (result instanceof tz.co.msingi.cims.integration.nhif.NhifClient.BulkResult r) return r.succeeded() + " of " + r.totalRequested() + " taken";
        if (result instanceof tz.co.msingi.cims.integration.nactvet.NactvetSubmissionClient.Status r) return r.state() + " · " + r.items().size() + " decided";
        if (result instanceof tz.co.msingi.cims.integration.nactvet.NactvetGateway.FeedbackPage r)
            return r.rows().size() + " rows · page " + r.pageNumber() + " of " + r.totalPages();
        if (result instanceof String s && s.length() <= 60) return "Reference " + s;
        return null;
    }

    private static String reference(ExternalSystem system, String op, Object[] args) {
        try {
            return switch (system) {
                case NECTA -> args.length >= 3 ? args[0] + " " + args[1] + " " + args[2] : null;
                case NACTVET_AWARDS -> args.length >= 2 ? args[0] + " " + args[1] : null;
                case NACTVET_CATALOGUE -> "institutions and programmes";
                case NACTVET_CURRICULUM -> args.length >= 5 ? args[2] + " " + args[3] + " " + args[4] + " · " + args[1] : null;
                case NACTVET_STUDENTS -> args.length >= 1 && args[0] instanceof String s0 ? s0 : null;
                case NACTVET_ENROLMENT -> args.length >= 5 ? args[1] + " " + args[2] + " · page " + args[3] : null;
                case NACTVET_MARKS -> args.length >= 5 ? args[2] + " · " + args[3] + " " + args[4] + " · " + args[1] : null;
                case NACTVET -> switch (op) {
                    case "upload" -> args.length >= 2 && args[0] instanceof tz.co.msingi.cims.integration.nactvet.NactvetGateway.Heading h
                            && args[1] instanceof Collection<?> c ? c.size() + " applicants · programme " + h.programmeId() : null;
                    case "fetchOutcomes" -> args.length >= 2 ? "feedback " + args[0] + " " + args[1] : null;
                    case "feedbackPage" -> args.length >= 3 ? "feedback " + args[0] + " " + args[1] + " · page " + args[2] : null;
                    case "confirmAdmission" -> args.length >= 2 ? String.valueOf(args[1]) : null;
                    default -> null;
                };
                case GEPG -> args.length >= 1 && args[0] instanceof GepgGateway.BillRequest b ? "bill " + b.billId() : null;
                case COLLECTION, NMB, CRDB -> null;
                case NACTVET_SUBMISSION -> args.length >= 3 && args[0] instanceof tz.co.msingi.cims.integration.nactvet.NactvetExamsClient.Upload u
                        && args[2] instanceof Collection<?> c ? u.path + " · " + c.size() + " student(s)"
                        : args.length >= 1 ? String.valueOf(args[0] instanceof String s ? s : op) : null;
                case HESLB -> args.length >= 2 ? args[0] + " " + args[1] + (args.length >= 3 && args[2] instanceof String k ? " " + k : "") : null;
                case NIDA -> args.length >= 1 && args[0] instanceof String nin ? "NIN …" + (nin.replaceAll("\\D", "").length() >= 4
                        ? nin.replaceAll("\\D", "").substring(nin.replaceAll("\\D", "").length() - 4) : "") : null;
                case MUSE -> args.length >= 1 && args[0] instanceof tz.co.msingi.cims.integration.muse.MuseClient.Journal j ? "journal " + j.batchRef() : null;
                case TAMISEMI -> args.length >= 2 ? args[0] + " · page " + args[1] : null;
                case NHIF -> switch (op) {
                    case "verifyStudentCard" -> args.length >= 2 && args[1] instanceof String c ? "card …" + (c.length() > 4 ? c.substring(c.length() - 4) : c) : null;
                    case "registerStudents" -> args.length >= 2 && args[1] instanceof Collection<?> c ? c.size() + " student(s)" : null;
                    case "applyForCards" -> args.length >= 5 && args[4] instanceof Collection<?> c ? "batch " + args[1] + " · " + c.size() + " student(s)" : null;
                    case "controlNumbers" -> args.length >= 2 ? "batch " + args[1] : null;
                    default -> op;
                };
                case SMS -> args.length >= 1 ? mask(String.valueOf(args[0])) + (args.length >= 4 && args[3] != null ? " · " + args[3] : "") : null;
            };
        } catch (RuntimeException e) {
            log.debug("Summary for the integration log not built: {}", e.toString());   // b408 (R-13)
            return null;
        }
    }

    /** 255700345678 → 255700***678: enough to trace a message, not to read the number off a screen. */
    static String mask(String phone) {
        String p = phone.replaceAll("\\s+", "");
        if (p.length() < 7) return "***";
        return p.substring(0, p.length() - 6) + "***" + p.substring(p.length() - 3);
    }
}
