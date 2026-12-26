# The record's shapes are read and written by name (kotlinx.serialization); its own rules ship with it and keep
# the serializers. Room, WorkManager, Compose and Health Connect ship theirs too.

# WorkManager starts these by class name, and a waiting reminder or backup has to survive an update.
-keep class ai.ebbflow.baseline.app.** extends androidx.work.ListenableWorker { <init>(...); }

# Kept so a crash report a person sends can be read.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
