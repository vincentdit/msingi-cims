package tz.co.msingi.cims.common.web;

import jakarta.validation.Valid;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.lang.annotation.Annotation;
import java.lang.reflect.*;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * b285: the checks written on request bodies and parameters are actually run. A body whose type carries checks (@NotBlank, @Size,
 * @Pattern, …) must be @Valid, a body with nested checked records must mark them @Valid, and a controller with checks on its
 * parameters must be @Validated; otherwise Spring silently skips them and bad values reach the database.
 */
class RequestValidationRulesTest {

    private static boolean isConstraint(Annotation a) {
        return a.annotationType().isAnnotationPresent(jakarta.validation.Constraint.class);
    }

    private static boolean hasConstraint(AnnotatedElement e) {
        return Arrays.stream(e.getAnnotations()).anyMatch(RequestValidationRulesTest::isConstraint);
    }

    /** Whether the type, or a record or list of records inside it, carries checks. */
    static boolean checked(Type t, Set<Class<?>> seen) {
        Class<?> c = raw(t);
        if (c == null || !seen.add(c)) return false;
        if (t instanceof ParameterizedType p) {
            for (Type a : p.getActualTypeArguments()) if (checked(a, seen)) return true;
        }
        if (c.isArray()) return checked(c.getComponentType(), seen);
        if (!c.getName().startsWith("tz.co.msingi")) return false;
        if (hasConstraint(c)) return true;
        for (Field f : c.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers())) continue;
            if (hasConstraint(f) || hasTypeUseConstraint(f.getAnnotatedType())) return true;
            if (checked(f.getGenericType(), seen)) return true;
        }
        if (c.isRecord()) {
            for (RecordComponent rc : c.getRecordComponents()) {
                if (hasConstraint(rc) || hasTypeUseConstraint(rc.getAnnotatedType())) return true;
            }
        }
        return false;
    }

    private static boolean hasTypeUseConstraint(AnnotatedType at) {
        if (Arrays.stream(at.getAnnotations()).anyMatch(RequestValidationRulesTest::isConstraint)) return true;
        if (at instanceof AnnotatedParameterizedType p) {
            for (AnnotatedType a : p.getAnnotatedActualTypeArguments()) if (hasTypeUseConstraint(a)) return true;
        }
        return false;
    }

    private static Class<?> raw(Type t) {
        if (t instanceof Class<?> c) return c;
        if (t instanceof ParameterizedType p) return (Class<?>) p.getRawType();
        return null;
    }

    /** Nested records with checks of their own must be marked @Valid where they are used, or their checks are skipped. */
    static void nestedUnmarked(Class<?> c, Set<Class<?>> seen, List<String> out) {
        if (c == null || !c.getName().startsWith("tz.co.msingi") || !seen.add(c)) return;
        for (Field f : c.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers())) continue;
            Type g = f.getGenericType();
            List<Class<?>> inner = new ArrayList<>();
            Class<?> r = raw(g);
            if (r != null && r.getName().startsWith("tz.co.msingi") && !r.isEnum()) inner.add(r);
            if (g instanceof ParameterizedType p) for (Type a : p.getActualTypeArguments()) {
                Class<?> ra = raw(a);
                if (ra != null && ra.getName().startsWith("tz.co.msingi") && !ra.isEnum()) inner.add(ra);
            }
            for (Class<?> i : inner) {
                if (checked(i, new HashSet<>())) {
                    boolean marked = f.isAnnotationPresent(Valid.class)
                            || (c.isRecord() && Arrays.stream(c.getRecordComponents()).filter(rc -> rc.getName().equals(f.getName()))
                                    .anyMatch(rc -> rc.isAnnotationPresent(Valid.class) || hasValidTypeUse(rc.getAnnotatedType())))
                            || hasValidTypeUse(f.getAnnotatedType());
                    if (!marked) out.add(c.getName() + "." + f.getName() + " holds " + i.getSimpleName() + " with checks but is not @Valid");
                }
                nestedUnmarked(i, seen, out);
            }
        }
    }

    private static boolean hasValidTypeUse(AnnotatedType at) {
        if (at.isAnnotationPresent(Valid.class)) return true;
        if (at instanceof AnnotatedParameterizedType p) {
            for (AnnotatedType a : p.getAnnotatedActualTypeArguments()) if (a.isAnnotationPresent(Valid.class)) return true;
        }
        return false;
    }

    @Test
    void everyCheckWrittenOnARequestIsRun() throws Exception {
        var scan = new ClassPathScanningCandidateComponentProvider(false);
        scan.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        List<String> problems = new ArrayList<>();
        int bodies = 0;
        for (var bd : scan.findCandidateComponents("tz.co.msingi.cims")) {
            Class<?> ctl = Class.forName(bd.getBeanClassName());
            boolean validated = ctl.isAnnotationPresent(Validated.class);
            for (Method m : ctl.getDeclaredMethods()) {
                Parameter[] ps = m.getParameters();
                for (int i = 0; i < ps.length; i++) {
                    Parameter p = ps[i];
                    if (p.isAnnotationPresent(RequestBody.class)) {
                        bodies++;
                        Type t = m.getGenericParameterTypes()[i];
                        boolean valid = p.isAnnotationPresent(Valid.class) || p.isAnnotationPresent(Validated.class);
                        if (!valid && checked(t, new HashSet<>())) {
                            problems.add(ctl.getSimpleName() + "." + m.getName() + ": body " + p.getType().getSimpleName() + " has checks but is not @Valid");
                        }
                        if (valid || checked(t, new HashSet<>())) {
                            Class<?> r = raw(t);
                            nestedUnmarked(r, new HashSet<>(), problems);
                            if (t instanceof ParameterizedType pt) for (Type a : pt.getActualTypeArguments()) nestedUnmarked(raw(a), new HashSet<>(), problems);
                        }
                    } else if (!validated && hasConstraint(p)) {
                        problems.add(ctl.getSimpleName() + "." + m.getName() + ": parameter " + p.getName() + " has checks but the controller is not @Validated");
                    }
                }
            }
        }
        assertThat(bodies).isGreaterThan(400);
        assertThat(new TreeSet<>(problems)).isEmpty();
    }
}
