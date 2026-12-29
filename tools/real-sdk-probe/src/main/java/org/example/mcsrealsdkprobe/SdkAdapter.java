package org.example.mcsrealsdkprobe;

import java.lang.reflect.Method;

/** Reflection isolates AAR API differences; it never implements SDK discovery itself. */
final class SdkAdapter {
    enum Family { SDK_3, SDK_4 }
    private final Class<?> facade;
    private final Class<?> contextType;
    private final Object context;
    private final String version;
    private final Family family;

    SdkAdapter(Class<?> facade, Class<?> contextType, Object context) throws Exception {
        this.facade = facade;
        this.contextType = contextType;
        this.context = context;
        // Known 3.x/4.x facades expose version directly. Do not require an internal class.
        version = String.valueOf(facade.getMethod("getSDKVersionName").invoke(null));
        if (version.startsWith("3.")) family = Family.SDK_3;
        else if (version.startsWith("4.")) family = Family.SDK_4;
        else throw new IllegalStateException("Unsupported SDK family");
        facade.getMethod("init", contextType, boolean.class).invoke(null, context, false);
    }

    String version() { return version; }
    Family family() { return family; }

    Object query(String name) throws Exception {
        return facade.getMethod(name, contextType).invoke(null, context);
    }

    String register(Object callback, Class<?> callbackType, String key, String secret)
            throws Exception {
        // Both examined families expose this overload. Never infer API changes from a major
        // version alone; a missing method is an explicit incompatibility, not a fake success.
        Method method = facade.getMethod("register", contextType, String.class,
                String.class, callbackType);
        method.invoke(null, context, key, secret, callback);
        return family == Family.SDK_3 ? "3.x register(Context,String,String,callback)"
                : "4.x register(Context,String,String,callback); observe timeout callback separately";
    }
}
