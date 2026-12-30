// A copy of Shared-Libraries-asoc's widget-kit (README.md). Plain Java on the platform's own RemoteViews, no dependency.
plugins { id("com.android.library") }

android {
    namespace = "com.asystemofcells.widgetkit"
    compileSdk = 36
    defaultConfig { minSdk = 31 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
