package cc.snapcopy.app.ui

import cc.snapcopy.app.data.TransferFile

/** A zero aspect records a failed decode. An unmeasured thumbnail can still load. */
internal fun TransferFile.hasPreview(aspects: Map<String, Float>): Boolean =
    (thumbnailUrl != null) && (aspects[encFilename] != 0f)

internal fun coverFile(files: List<TransferFile>, aspects: Map<String, Float>): TransferFile? =
    files.firstOrNull { it.hasPreview(aspects) }

internal data class Tile(val file: TransferFile, val span: Int, val rowRatio: Float)

internal fun mosaic(files: List<TransferFile>, aspects: Map<String, Float>, columns: Int): List<Tile> = buildList {
    val row = mutableListOf<Pair<TransferFile, Float>>()
    fun finishRow() {
        if (row.isEmpty()) return
        val rowRatio = row.sumOf { [_, ratio] -> ratio.toDouble() }.toFloat()
        row.forEachIndexed { index, [file] ->
            val span = (columns / row.size) + if (index < (columns % row.size)) 1 else 0
            add(Tile(file, span, rowRatio))
        }
        row.clear()
    }
    for (file in files) {
        val ratio = if (file.hasPreview(aspects)) aspects[file.encFilename] ?: 0.8f else 1f
        if (ratio > 1f) {
            finishRow()
            add(Tile(file, columns, ratio))
        } else {
            row.add(file to ratio)
            if (row.size == columns) finishRow()
        }
    }
    finishRow()
}
