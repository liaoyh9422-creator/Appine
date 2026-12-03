package com.appine.environment;

import android.content.Context;

import com.appine.core.PRootConfig;

/** Injects user-managed variables into every PRoot launch. */
public final class EnvironmentVariableResolver {
    private EnvironmentVariableResolver() {
    }

    public static void apply(Context context, PRootConfig.Builder builder) {
        builder.addEnvs(EnvironmentVariableStore.get(context).values());
    }
}
