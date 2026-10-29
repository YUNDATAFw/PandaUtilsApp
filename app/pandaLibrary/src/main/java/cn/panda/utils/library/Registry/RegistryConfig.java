package cn.panda.utils.library.Registry;

import java.lang.annotation.*;

@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
@Documented
public @interface RegistryConfig {
    String value() default "";
}
