package cc.snapcopy.app.ui

import cc.snapcopy.app.data.TransferFile

/** Unmeasured previews use a portrait ratio. Zero marks a failed decode. */
private fun TransferFile.previewRatio(aspects: Map<TransferFile, Float>): Float {

  if (thumbnailUrl == null && securePreview == null) return 0f
  return aspects[this] ?: .8f
}

internal fun TransferFile.hasPreview(aspects: Map<TransferFile, Float>): Boolean =
  previewRatio(aspects) > 0f

internal fun coverFile(
  files: List<TransferFile>,
  aspects: Map<TransferFile, Float>,
): TransferFile? = files.firstOrNull { it.hasPreview(aspects) }

internal data class Tile(val file: TransferFile, val span: Int, val rowRatio: Float)

internal fun mosaic(
  files: List<TransferFile>,
  aspects: Map<TransferFile, Float>,
  columns: Int,
): List<Tile> = buildList(files.size) {

  var rowStart = 0
  var rowRatio = 0f

  fun finishRow(end: Int) {

    val count = end - rowStart

    for (index in rowStart until end) {
      val span = columns / count + if (index - rowStart < columns % count) 1 else 0

      add(Tile(files[index], span, rowRatio))
    }

    rowStart = end

    rowRatio = 0f
  }

  files.forEachIndexed { index, file ->

    val preview = file.previewRatio(aspects)
    val ratio = if (preview > 0f) preview else 1f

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
