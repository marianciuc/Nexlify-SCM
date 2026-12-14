package com.marianciuc.nexifly.inventory.support;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;

import org.springframework.beans.factory.config.BeanPostProcessor;

/**
 * Counts JDBC statements: wraps the application {@link DataSource} in a proxy whose connections count every
 * {@code prepareStatement}, {@code prepareCall} and {@code createStatement}. Used to prove that a list endpoint does
 * not run a query per row. Register it as a static {@code @Bean}; tests {@code @Autowired} it.
 */
public final class StatementCounter implements BeanPostProcessor {

    /** Per calling thread, so pool housekeeping or a scheduler on another thread never inflates a count. */
    private final ThreadLocal<AtomicInteger> statements = ThreadLocal.withInitial(AtomicInteger::new);

    /** The number of statements {@code work} created on the calling thread (work handed to other threads is not counted). */
    public int count(Runnable work) {
        int before = statements.get().get();
        work.run();
        return statements.get().get() - before;
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof DataSource ds && !Proxy.isProxyClass(bean.getClass())) {
            return Proxy.newProxyInstance(DataSource.class.getClassLoader(), new Class<?>[] {DataSource.class},
                    (proxy, method, args) -> {
                        Object result = call(ds, method, args);
                        return result instanceof Connection c && "getConnection".equals(method.getName()) ? counting(c) : result;
                    });
        }
        return bean;
    }

    private Connection counting(Connection real) {
        InvocationHandler handler = (proxy, method, args) -> {
            String name = method.getName();
            if (name.equals("prepareStatement") || name.equals("prepareCall") || name.equals("createStatement")) {
                statements.get().incrementAndGet();
            }
            return call(real, method, args);
        };
        return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(), new Class<?>[] {Connection.class}, handler);
    }

    private static Object call(Object target, Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }
}
