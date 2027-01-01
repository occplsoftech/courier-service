package com.courier.shared.lookup;

import org.aopalliance.intercept.MethodInterceptor;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.repository.core.support.RepositoryFactoryBeanSupport;
import org.springframework.stereotype.Component;

import java.lang.reflect.Method;

/** Makes the repositories marked {@link RememberedInRun} remember their answers during a {@link LookupRun}. */
@Component
class RememberedLookups implements BeanPostProcessor {

    @Override
    public Object postProcessBeforeInitialization(Object bean, String beanName) {
        if (bean instanceof RepositoryFactoryBeanSupport<?, ?, ?> factoryBean) {
            factoryBean.addRepositoryFactoryCustomizer(factory -> factory.addRepositoryProxyPostProcessor((proxy, repository) -> {
                if (repository.getRepositoryInterface().isAnnotationPresent(RememberedInRun.class)) {
                    proxy.addAdvice(0, remember(repository.getRepositoryInterface()));
                }
            }));
        }
        return bean;
    }

    static MethodInterceptor remember(Class<?> repository) {
        return call -> LookupRun.active() && isLookup(call.getMethod())
                ? LookupRun.answer(repository, call.getMethod(), call.getArguments(), call::proceed)
                : call.proceed();
    }

    /** Reads only: never a write, and never a read that takes a lock. */
    static boolean isLookup(Method method) {
        String name = method.getName();
        return (name.startsWith("find") || name.startsWith("search") || name.startsWith("exists") || name.startsWith("has"))
                && !AnnotatedElementUtils.hasAnnotation(method, Modifying.class)
                && !AnnotatedElementUtils.hasAnnotation(method, Lock.class);
    }
}
