import com.android.build.api.variant.HostTestBuilder

plugins {
    alias(libs.plugins.yuyu.android.library)
    alias(libs.plugins.yuyu.hilt)
    alias(libs.plugins.room)
}

android {
    namespace = "com.twilighty.yuyu.core.database"
}

androidComponents {
    onVariants { variant ->
        // MigrationTestHelper reads the exported schemas as assets in the Robolectric tests.
        variant.hostTests[HostTestBuilder.UNIT_TEST_TYPE]?.sources?.assets?.addStaticSourceDirectory("$projectDir/schemas")
    }
}

room {
    // Exported schemas are committed so every future version ships a tested migration.
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    api(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    testImplementation(libs.androidx.room.testing)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
}
