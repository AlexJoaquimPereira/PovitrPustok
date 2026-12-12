package com.biblia.povitrpustok.testutil

import com.biblia.povitrpustok.domain.model.UserDataImportResult
import com.biblia.povitrpustok.domain.repository.UserDataTransfer
import java.io.InputStream
import java.io.OutputStream

/**
 * Scriptable [UserDataTransfer] for ViewModel tests: records what was written
 * or read and lets a test inject the merge outcome or a failure.
 */
class FakeUserDataTransfer : UserDataTransfer {

    var exported: ByteArray? = null
        private set

    var imported: ByteArray? = null
        private set

    var exportFailure: Exception? = null
    var importFailure: Exception? = null

    var importResult: UserDataImportResult = UserDataImportResult(
        rowsInserted = 0,
        rowsUpdated = 0,
        skippedDuplicates = 0,
        anchorCollisions = 0,
        joinsOffered = 0,
        joinsApplied = 0,
        joinsUpdated = 0
    )

    override suspend fun export(output: OutputStream) {
        exportFailure?.let { throw it }
        val bytes = """{"exported":true}""".toByteArray()
        exported = bytes
        output.write(bytes)
    }

    override suspend fun import(input: InputStream): UserDataImportResult {
        imported = input.readBytes()
        importFailure?.let { throw it }
        return importResult
    }
}
