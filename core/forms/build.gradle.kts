plugins {
    alias(libs.plugins.yuyu.android.library)
    alias(libs.plugins.yuyu.android.compose)
}

android {
    namespace = "com.twilighty.yuyu.core.forms"
}

// Registration questions (RegistrationField) as a Compose form, with the
// server's validation and "show only if" rules. Shared by registration and
// feedback (:feature:attendee) and Add walk-in (:feature:checkin).
dependencies {
    api(project(":core:network"))
    implementation(project(":core:designsystem"))
}
