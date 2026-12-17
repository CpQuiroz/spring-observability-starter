package com.otro.vendor;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Anotacion propia del consumer con el mismo simple name que la anotacion del starter.
 * Sirve para verificar que el duck typing por getSimpleName funciona sin importar el package.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.FIELD, ElementType.METHOD, ElementType.RECORD_COMPONENT})
public @interface PII {}
