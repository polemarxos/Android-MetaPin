package com.polemarxos.metapin.core.container

import com.polemarxos.metapin.core.MetaEdit
import com.polemarxos.metapin.core.exif.ExifEditor
import com.polemarxos.metapin.core.exif.NewVal
import com.polemarxos.metapin.core.exif.T
import com.polemarxos.metapin.core.exif.Tiff
import com.polemarxos.metapin.core.io.Data

/** TIFF and DNG: the whole file is one TIFF structure, changed in place (new IFDs go at the end). */
object TiffFile {
    fun xmp(d: Data): String? = runCatching {
        val t = Tiff.parse(d)
        t.ifd0[T.XMP]?.let { String(t.value(it), Charsets.UTF_8).trimEnd('\u0000') }
    }.getOrNull()

    fun apply(d: Data, edit: MetaEdit): Boolean {
        val extra = HashMap<Int, NewVal?>()
        if (!edit.stripAll) {
            ExifBlock.xmp(xmp(d), edit)?.let { nx ->
                extra[T.XMP] = if (nx.isEmpty()) null else nx.toByteArray(Charsets.UTF_8).let { NewVal(T.BYTE, it.size.toLong(), it) }
            }
        }
        return ExifEditor.apply(d, edit, stripInPlace = true, extra0 = extra)
    }
}
