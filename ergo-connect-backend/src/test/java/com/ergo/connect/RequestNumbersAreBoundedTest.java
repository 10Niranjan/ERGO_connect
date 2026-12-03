package com.ergo.connect;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.AnnotatedArrayType;
import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.AnnotatedParameterizedType;
import java.lang.reflect.AnnotatedType;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Parameter;
import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.constraints.Digits;

/**
 * Every decimal a client can send has a {@code @Digits} limit, so a number too big for its column is refused (400/422)
 * instead of failing in the database (500). The absurd exponents {@code @Digits} itself cannot handle are refused
 * earlier, by {@code common.config.JsonNumbersConfig}.
 */
class RequestNumbersAreBoundedTest {

	@Test
	void everyBigDecimalInARequestBodyHasADigitsLimit() throws Exception {
		var scanner = new ClassPathScanningCandidateComponentProvider(false);
		scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
		List<String> unbounded = new ArrayList<>();
		Set<Class<?>> seen = new HashSet<>();
		int checked = 0;
		for (BeanDefinition bean : scanner.findCandidateComponents("com.ergo.connect")) {
			for (Method method : Class.forName(bean.getBeanClassName()).getDeclaredMethods()) {
				for (Parameter parameter : method.getParameters()) {
					if (parameter.isAnnotationPresent(RequestBody.class) || parameter.isAnnotationPresent(RequestPart.class)) {
						checked += walk(parameter.getAnnotatedType(), parameter, method.getDeclaringClass().getSimpleName() + "."
								+ method.getName(), seen, unbounded);
					}
				}
			}
		}
		assertThat(checked).as("decimals found in request bodies (the scan must see some)").isPositive();
		assertThat(unbounded).as("BigDecimal request fields without @Digits").isEmpty();
	}

	/** Returns how many BigDecimals it checked. {@code holder} carries the annotations of the field or parameter. */
	private static int walk(AnnotatedType type, AnnotatedElement holder, String where, Set<Class<?>> seen, List<String> unbounded) {
		if (type instanceof AnnotatedParameterizedType generic) {
			int n = 0;
			for (AnnotatedType argument : generic.getAnnotatedActualTypeArguments()) {
				n += walk(argument, null, where + "<>", seen, unbounded);
			}
			return n;
		}
		if (!(type.getType() instanceof Class<?> raw)) {
			return 0;
		}
		if (raw == BigDecimal.class) {
			boolean bounded = type.isAnnotationPresent(Digits.class) || (holder != null && holder.isAnnotationPresent(Digits.class));
			if (!bounded) {
				unbounded.add(where);
			}
			return 1;
		}
		if (type instanceof AnnotatedArrayType array) {
			return walk(array.getAnnotatedGenericComponentType(), null, where + "[]", seen, unbounded);
		}
		if (raw == Object.class || raw.getName().startsWith("tools.jackson.") || raw.getName().startsWith("com.fasterxml.")) {
			unbounded.add(where + " (untyped: a number in it is not checked)");
			return 0;
		}
		if (raw.isEnum() || !raw.getName().startsWith("com.ergo.connect.") || !seen.add(raw)) {
			return 0;
		}
		int n = 0;
		if (raw.isRecord()) {
			for (RecordComponent component : raw.getRecordComponents()) {
				n += walk(component.getAnnotatedType(), component.getAccessor(), raw.getSimpleName() + "." + component.getName(), seen,
						unbounded);
			}
		}
		else {
			for (Class<?> c = raw; c != null && c != Object.class; c = c.getSuperclass()) { // inherited fields too
				for (Field field : c.getDeclaredFields()) {
					if (!Modifier.isStatic(field.getModifiers())) {
						n += walk(field.getAnnotatedType(), field, c.getSimpleName() + "." + field.getName(), seen, unbounded);
					}
				}
			}
		}
		return n;
	}

}
