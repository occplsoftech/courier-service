package com.courier.testsupport;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.expression.EvaluationContext;
import org.springframework.expression.Expression;
import org.springframework.security.access.expression.ExpressionUtils;
import org.springframework.security.access.expression.method.DefaultMethodSecurityExpressionHandler;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.util.SimpleMethodInvocation;

/**
 * Evaluates the {@code @PreAuthorize} expression of a real method against a synthetic principal,
 * without a Spring context. Expressions that reference {@code @beans} are not supported and fail.
 */
public final class PreAuthorizeProbe {

    private PreAuthorizeProbe() {}

    public static boolean allows(Class<?> type, String method, Set<String> roles, Set<String> authorities) {
        List<Method> candidates = new ArrayList<>();
        for (Method m : type.getMethods()) {
            if (m.getName().equals(method)) candidates.add(m);
        }
        for (Method m : type.getDeclaredMethods()) {
            if (m.getName().equals(method) && !candidates.contains(m)) candidates.add(m);
        }
        if (candidates.isEmpty()) {
            throw new IllegalStateException("No method " + method + " on " + type.getName());
        }

        Set<String> expressions = new LinkedHashSet<>();
        for (Method m : candidates) {
            PreAuthorize pa = AnnotatedElementUtils.findMergedAnnotation(m, PreAuthorize.class);
            if (pa == null) pa = AnnotatedElementUtils.findMergedAnnotation(type, PreAuthorize.class);
            if (pa == null) {
                throw new IllegalStateException("No @PreAuthorize on " + type.getName() + "." + method);
            }
            expressions.add(pa.value());
        }
        if (expressions.size() > 1) {
            throw new IllegalStateException(
                    "Overloads of " + type.getName() + "." + method + " have different @PreAuthorize: " + expressions);
        }

        Set<String> granted = new LinkedHashSet<>();
        for (String r : roles) granted.add("ROLE_" + r);
        granted.addAll(authorities);
        Authentication auth = new TestingAuthenticationToken("probe", "n/a", granted.toArray(new String[0]));

        Method target = candidates.get(0);
        Object instance = new org.springframework.objenesis.SpringObjenesis().newInstance(type);
        DefaultMethodSecurityExpressionHandler handler = new DefaultMethodSecurityExpressionHandler();
        EvaluationContext ctx = handler.createEvaluationContext(auth, new SimpleMethodInvocation(instance, target));
        Expression expr = handler.getExpressionParser().parseExpression(expressions.iterator().next());
        return ExpressionUtils.evaluateAsBoolean(expr, ctx);
    }
}
