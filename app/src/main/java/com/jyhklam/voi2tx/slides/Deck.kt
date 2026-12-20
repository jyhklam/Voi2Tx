package com.jyhklam.voi2tx.slides

import com.jyhklam.voi2tx.domain.MapBranch

/** A slide deck as plain data; [PptxWriter] turns it into an editable PowerPoint file. */
data class Deck(val title: String, val slides: List<Slide>)

/** One slide. [notes] become the slide's speaker notes. */
sealed interface Slide {
    val notes: String?
}

/** Big title in the middle, with a few smaller lines under it. */
data class TitleSlide(val title: String, val lines: List<String>, override val notes: String? = null) : Slide

/** A heading and a bullet list; a bullet's [Bullet.sub] is a smaller line under it (a meaning, an answer). */
data class BulletSlide(val title: String, val bullets: List<Bullet>, override val notes: String? = null) : Slide

data class Bullet(val text: String, val sub: String? = null)

/** A heading and a table whose first row is [header]. */
data class TableSlide(val title: String, val header: List<String>, val rows: List<List<String>>, override val notes: String? = null) : Slide

/** A mind map: [centre] in the middle, each branch around it, its leaves further out, all joined by connectors. */
data class MindMapSlide(val centre: String, val branches: List<MapBranch>, override val notes: String? = null) : Slide

/** A heading, one photo fitted to the slide, and a caption. */
class PictureSlide(val title: String, val jpeg: ByteArray, val widthPx: Int, val heightPx: Int, val caption: String, override val notes: String? = null) : Slide
