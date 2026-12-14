package cc.snapcopy.app.ui

import cc.snapcopy.app.data.TransferFile

/** A zero aspect records a failed decode. An unmeasured thumbnail can still load. */
internal fun TransferFile.hasPreview(aspects: Map<String, Float>): Boolean =
  (thumbnailUrl != null) && (aspects[encFilename] != 0f)

internal fun coverFile(files: List<TransferFile>, aspects: Map<String, Float>): TransferFile? =
  files.firstOrNull {

    it.hasPreview(aspects)
  }

internal data class Tile(val file: TransferFile, val span: Int, val rowRatio: Float)

internal fun mosaic(
  files: List<TransferFile>,
  aspects: Map<String, Float>,
  columns: Int,
): List<Tile> =
  buildList(files.size) {

    var rowStart = 0
    var rowRatio = 0f

    fun finishRow(end: Int) {

      val count = end - rowStart

      for (index in rowStart until end) {
        val span =
          columns / count +
            if (index - rowStart < columns % count) {
              1
            } else {
              0
            }

        add(Tile(files[index], span, rowRatio))
      }

      rowStart = end

      rowRatio = 0f
    }

    files.forEachIndexed { index, file ->

      val ratio =
        if (file.thumbnailUrl == null) {
          1f
        } else {
          when (val measured = aspects[file.encFilename]) {
            null -> 0.8f
            0f -> 1f
            else -> measured
          }
        }

      if (ratio > 1f) {
        finishRow(index)
        add(Tile(file, columns, ratio))
        rowStart = index + 1
      } else {
        rowRatio += ratio

        if (index + 1 - rowStart == columns) {
          finishRow(index + 1)
        }
      }
    }

    finishRow(files.size)
  }
