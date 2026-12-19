import fs from "node:fs";
import path from "node:path";

const root = process.cwd();
const ui = path.resolve(root, process.argv[2] || "ui-source");
const copy = (from, to) => {
  fs.mkdirSync(path.dirname(to), { recursive: true });
  fs.cpSync(from, to, { recursive: true, force: true });
};
const javaSource = path.join(root, "android/android/app/src/main/java/com/wskbuild/mydeepseek");
const javaTarget = path.join(ui, "android/android/app/src/main/java/com/wskbuild/mydeepseek");
copy(javaSource, javaTarget);
for (const rel of [
  "web/src/shared/hybrid-auth-plugin.ts",
  "web/src/components/HybridTokenSettings.tsx",
  "web/src/components/AccountField.tsx"
]) copy(path.join(root, rel), path.join(ui, rel));

const gradleRoot = path.join(ui, "android/android/build.gradle");
let rootGradle = fs.readFileSync(gradleRoot, "utf8");
if (!rootGradle.includes("kotlin-gradle-plugin")) {
  rootGradle = rootGradle.replace(
    "classpath 'com.android.tools.build:gradle:8.13.0'",
    "classpath 'com.android.tools.build:gradle:8.13.0'\n        classpath 'org.jetbrains.kotlin:kotlin-gradle-plugin:2.1.0'\n        classpath 'org.jetbrains.kotlin:kotlin-serialization:2.1.0'"
  );
}
if (!rootGradle.includes("maven-central.storage-download.googleapis.com")) {
  rootGradle = rootGradle.replace(/mavenCentral\(\)/g,
    "maven { url 'https://maven-central.storage-download.googleapis.com/maven2/' }\n        mavenCentral()");
}
fs.writeFileSync(gradleRoot, rootGradle);

const appGradle = path.join(ui, "android/android/app/build.gradle");
let app = fs.readFileSync(appGradle, "utf8");
if (!app.includes("org.jetbrains.kotlin.android")) {
  app = app.replace(
    "apply plugin: 'com.android.application'",
    "apply plugin: 'com.android.application'\napply plugin: 'org.jetbrains.kotlin.android'\napply plugin: 'org.jetbrains.kotlin.plugin.serialization'"
  );
}
if (!app.includes("abiFilters")) {
  app = app.replace(
    "versionName appVersionName",
    "versionName appVersionName\n        ndk { abiFilters 'armeabi-v7a' }"
  );
}
if (!app.includes("ktor-server-netty")) {
  app = app.replace(
    'implementation "com.squareup.okhttp3:okhttp:4.12.0"',
    'implementation "com.squareup.okhttp3:okhttp:4.12.0"\n    implementation "io.ktor:ktor-server-core:3.0.3"\n    implementation "io.ktor:ktor-server-netty:3.0.3"\n    implementation "io.ktor:ktor-server-cors:3.0.3"\n    implementation "org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3"\n    implementation "org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0"\n    implementation "org.bouncycastle:bcprov-jdk18on:1.79"'
  );
}
if (!app.includes("kotlinOptions")) {
  app = app.replace(
    "    buildTypes {",
    "    kotlinOptions { jvmTarget = '21' }\n    buildTypes {"
  );
}
fs.writeFileSync(appGradle, app);

const manifestPath = path.join(ui, "android/android/app/src/main/AndroidManifest.xml");
let manifest = fs.readFileSync(manifestPath, "utf8");
if (!manifest.includes("FOREGROUND_SERVICE_SPECIAL_USE")) {
  manifest = manifest.replace(
    '<manifest xmlns:android="http://schemas.android.com/apk/res/android">',
    '<manifest xmlns:android="http://schemas.android.com/apk/res/android">\n    <uses-permission android:name="android.permission.FOREGROUND_SERVICE" />\n    <uses-permission android:name="android.permission.FOREGROUND_SERVICE_SPECIAL_USE" />\n    <uses-permission android:name="android.permission.POST_NOTIFICATIONS" />'
  );
}
if (!manifest.includes('android:usesCleartextTraffic="true"')) {
  manifest = manifest.replace("<application", '<application android:usesCleartextTraffic="true"');
}
if (!manifest.includes("HybridServerService")) {
  manifest = manifest.replace(
    "    </application>",
    '        <service android:name=".server.HybridServerService" android:exported="false" android:foregroundServiceType="specialUse">\n            <property android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE" android:value="Hosts the user-started loopback OpenAI-compatible API server." />\n        </service>\n    </application>'
  );
}
fs.writeFileSync(manifestPath, manifest);

const mainPath = path.join(javaTarget, "MainActivity.java");
let main = fs.readFileSync(mainPath, "utf8");
if (!main.includes("HybridServerService.start(this)")) {
  main = main.replace(
    "        super.onCreate(savedInstanceState);",
    "        super.onCreate(savedInstanceState);\n        com.wskbuild.mydeepseek.server.HybridServerService.start(this);"
  );
}
fs.writeFileSync(mainPath, main);

const webRoot = path.join(ui, "android/android/app/src/main/assets/public");
fs.mkdirSync(webRoot, { recursive: true });
console.log("Hybrid Android sources prepared at " + ui);
