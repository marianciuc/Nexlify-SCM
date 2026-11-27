package com.marianciuc.nexifly.commons.test;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.beans.factory.annotation.AnnotatedBeanDefinition;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.util.ClassUtils;

/**
 * BL-16 / ADR-019 guard, plain reflection over a classpath scan (no ArchUnit): every {@code @Scheduled} method under
 * a base package must be either
 * <ul>
 *   <li>under ShedLock — {@code @SchedulerLock(name, lockAtMostFor)} with a non-blank name that is unique within the
 *       service and an explicit {@code lockAtMostFor}, or</li>
 *   <li>an exempt per-row worker marked {@code @SkipLockedJob("why")} (rows claimed {@code FOR UPDATE SKIP LOCKED}),</li>
 * </ul>
 * and every {@code cron} must name its {@code zone} (note 29 §6a: pods run in UTC). Usage in a service test:
 * <pre>{@code
 * @Test void scheduledJobsAreLocked() { ScheduledJobLockGuard.assertAllScheduledJobsLocked("com.marianciuc.nexifly.orders"); }
 * }</pre>
 */
public final class ScheduledJobLockGuard {

    static final String SKIP_LOCKED = "com.marianciuc.nexifly.commons.scheduling.SkipLockedJob";

    private ScheduledJobLockGuard() {
    }

    /** @return the {@code @Scheduled} methods found (for a sanity assertion), e.g. {@code OutboxRelay#scheduledRelay} */
    public static List<String> assertAllScheduledJobsLocked(String basePackage) {
        List<String> found = new ArrayList<>();
        List<String> violations = new ArrayList<>();
        Map<String, String> lockNames = new HashMap<>();
        for (Class<?> type : scan(basePackage)) {
            for (Method method : type.getDeclaredMethods()) {
                Set<Scheduled> schedules = AnnotatedElementUtils.getMergedRepeatableAnnotations(method, Scheduled.class);
                if (schedules.isEmpty()) {
                    continue;
                }
                String where = type.getSimpleName() + "#" + method.getName();
                found.add(where);
                for (Scheduled s : schedules) {
                    if (!s.cron().isBlank() && s.zone().isBlank()) {
                        violations.add(where + ": cron \"" + s.cron() + "\" without an explicit zone");
                    }
                }
                SchedulerLock lock = AnnotatedElementUtils.findMergedAnnotation(method, SchedulerLock.class);
                boolean exempt = isSkipLocked(method);
                if (lock == null && !exempt) {
                    violations.add(where + ": @Scheduled without @SchedulerLock (or @SkipLockedJob for a "
                            + "FOR UPDATE SKIP LOCKED worker, ADR-019)");
                    continue;
                }
                if (lock != null) {
                    if (lock.name().isBlank()) {
                        violations.add(where + ": @SchedulerLock without a name");
                    } else {
                        String previous = lockNames.putIfAbsent(lock.name(), where);
                        if (previous != null) {
                            violations.add(where + ": lock name \"" + lock.name() + "\" already used by " + previous);
                        }
                    }
                    if (lock.lockAtMostFor().isBlank()) {
                        violations.add(where + ": @SchedulerLock without lockAtMostFor");
                    }
                    if (method.getReturnType().isPrimitive() && method.getReturnType() != void.class) {
                        violations.add(where + ": ShedLock cannot proxy a method returning a primitive");
                    }
                }
            }
        }
        if (!violations.isEmpty()) {
            throw new AssertionError("Scheduled jobs violating ADR-019 / note 29 §6a:\n  - "
                    + String.join("\n  - ", violations));
        }
        return found;
    }

    private static boolean isSkipLocked(Method method) {
        for (var a : method.getAnnotations()) {
            if (a.annotationType().getName().equals(SKIP_LOCKED)) {
                return true;
            }
        }
        return false;
    }

    private static Set<Class<?>> scan(String basePackage) {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false) {
            @Override
            protected boolean isCandidateComponent(AnnotatedBeanDefinition beanDefinition) {
                return true; // every class, also abstract ones and nested ones
            }
        };
        scanner.addIncludeFilter((reader, factory) -> true);
        Set<Class<?>> classes = new java.util.LinkedHashSet<>();
        ClassLoader loader = ScheduledJobLockGuard.class.getClassLoader();
        Set<String> names = new TreeSet<>();
        for (BeanDefinition bd : scanner.findCandidateComponents(basePackage)) {
            names.add(bd.getBeanClassName());
        }
        for (String name : names) {
            try {
                classes.add(ClassUtils.forName(name, loader));
            } catch (ClassNotFoundException e) {
                throw new AssertionError("Cannot load " + name, e);
            } catch (LinkageError e) {
                // optional dependency missing on the test classpath: such a class cannot be a running job here
            }
        }
        return classes;
    }
}
