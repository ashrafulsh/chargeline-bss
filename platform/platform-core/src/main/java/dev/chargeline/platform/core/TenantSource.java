package dev.chargeline.platform.core;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
public @interface TenantSource {

  Kind value();

  String[] role() default {};

  String link() default "";

  enum Kind {
    TOKEN,
    NF,
    SIGNED_LINK,
    SLUG,
    SERVICE_PATH,
    MESSAGE,
    JOB,
    PLATFORM,
    NONE
  }
}
