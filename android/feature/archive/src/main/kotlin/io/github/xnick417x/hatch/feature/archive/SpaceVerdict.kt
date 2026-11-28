package io.github.xnick417x.hatch.feature.archive

import io.github.xnick417x.hatch.engine.SpacePlan

// Something about a space plan worth explaining next to the verdict.
sealed interface SpaceNote {
    // The output is on another volume, so the space the archive gives back can't be used for it.
    data object OtherVolume : SpaceNote

    // One solid block can only be freed once all of it is out, which is what sets the space needed. [suggestKeep] when keeping the archive would fit.
    data class SolidBlock(val suggestKeep: Boolean) : SpaceNote

    // The volume can't free space inside a file (FAT32, exFAT), so the archive stays whole until the end.
    data object KeptWhole : SpaceNote

    // The engine's own reason for refusing, written to be shown as it is.
    data class Refusal(val text: String) : SpaceNote

    // Files are already where the archive extracts to; the person is asked about them first.
    data class FilesInTheWay(val count: Long) : SpaceNote
}

// The other mode, offered when it would fit and this one doesn't.
enum class ModeOffer {
    KEEP_ARCHIVE,
    IN_PLACE,
}

data class SpaceVerdict(
    val fits: Boolean,
    val needed: Long,
    val free: Long,
    val freeAfter: Long,
    val keepFree: Long,
    val notes: List<SpaceNote>,
    val offer: ModeOffer?,
)

// Turns the engine's plan into what the screen says about it. Kept apart from the UI so every flag can be checked without rendering anything. [inPlaceAllowed] is false for archives that can only be extracted while keeping them, so switching to in place is never offered for those.
fun spaceVerdict(plan: SpacePlan, inPlaceAllowed: Boolean = true): SpaceVerdict {
    val fits = plan.fits && plan.refusal == null
    val inPlace = !plan.keepArchive
    // A run that started can't change mode, and neither can one the engine refused for a reason that has nothing to do with space.
    val offer = when {
        fits || !plan.either || plan.refusal != null -> null
        inPlace && plan.normalFits -> ModeOffer.KEEP_ARCHIVE
        !inPlace && plan.inPlaceFits && inPlaceAllowed -> ModeOffer.IN_PLACE
        else -> null
    }
    val notes = buildList {
        plan.refusal?.let { add(SpaceNote.Refusal(it)) }
        // Both only matter when the archive is given back as it goes; a kept archive never frees anything, wherever the output is.
        if (inPlace && !plan.reclaims) add(SpaceNote.OtherVolume)
        if (inPlace && plan.archiveKeptWhole) add(SpaceNote.KeptWhole)
        if (inPlace && plan.solidBlockBound) {
            add(SpaceNote.SolidBlock(suggestKeep = !fits && plan.either && plan.normalFits))
        }
        if (plan.existingCount > 0) add(SpaceNote.FilesInTheWay(plan.existingCount))
    }
    return SpaceVerdict(
        fits = fits,
        needed = plan.needed,
        free = plan.free,
        freeAfter = plan.freeAfter,
        keepFree = plan.keepFree,
        notes = notes,
        offer = offer,
    )
}
