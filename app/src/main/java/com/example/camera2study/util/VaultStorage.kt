package com.example.camera2study.util

import android.content.Context
import java.io.File

object VaultStorage {
    fun writeDirectory(context: Context) = File(context.getExternalFilesDir(null) ?: context.filesDir, "private_vault")

    fun files(context: Context): List<File> =
        listOfNotNull(context.getExternalFilesDir(null), context.filesDir)
            .distinct().flatMap { File(it, "private_vault").listFiles().orEmpty().asList() }
}
