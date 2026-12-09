package com.johnanderson.familyportal

import com.johnanderson.familyportal.core.CameraConfig
import com.johnanderson.familyportal.ha.HomeAssistantCatalog
import com.johnanderson.familyportal.ha.HomeAssistantEntityChoice
import com.johnanderson.familyportal.ha.findLogicalCamera
import com.johnanderson.familyportal.ha.isLikelyCameraSubstream
import com.johnanderson.familyportal.ha.logicalCameras
import com.johnanderson.familyportal.ha.pairStreams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeAssistantCameraClassificationTest {
    @Test
    fun classifiesCommonSubstreamNames() {
        assertTrue(camera("camera.doorbell_sub_4", "Doorbell Sub").isLikelyCameraSubstream())
        assertTrue(camera("camera.driveway_lowres", "Driveway").isLikelyCameraSubstream())
        assertTrue(camera("camera.front_yard_low_resolution", "Front Yard Low Resolution").isLikelyCameraSubstream())
    }

    @Test
    fun groupsFrigateMainAndSubEntitiesAsOneLogicalCamera() {
        val catalog = HomeAssistantCatalog(
            personSensors = emptyList(),
            cameras = listOf(
                camera("camera.whole_house_frigate_doorbell", "Frigate Doorbell"),
                camera("camera.doorbell_sub_2", "Frigate Doorbell Sub 2"),
                camera("camera.whole_house_frigate_driveway", "Frigate Driveway"),
            ),
        )

        val cameras = catalog.logicalCameras()

        assertEquals(2, cameras.size)
        assertEquals(
            "camera.doorbell_sub_2",
            cameras.first { it.main.name == "Frigate Doorbell" }.preview?.entityId,
        )
        assertNull(cameras.first { it.main.name == "Frigate Driveway" }.preview)
    }

    @Test
    fun doesNotGuessWhenFriendlyNamePairingIsAmbiguous() {
        val catalog = HomeAssistantCatalog(
            personSensors = emptyList(),
            cameras = listOf(
                camera("camera.frigate_doorbell", "Frigate Doorbell"),
                camera("camera.doorbell_sub", "Frigate Doorbell Sub"),
                camera("camera.doorbell_sub_2", "Frigate Doorbell Sub 2"),
            ),
        )

        assertNull(catalog.logicalCameras().single().preview)
    }

    @Test
    fun resolvesExactEntityBeforeFriendlyName() {
        val catalog = HomeAssistantCatalog(
            personSensors = emptyList(),
            cameras = listOf(
                camera("camera.lorex_doorbell", "Doorbell"),
                camera("camera.frigate_doorbell", "Doorbell"),
            ),
        )

        assertEquals(
            "camera.frigate_doorbell",
            catalog.findLogicalCamera("camera.frigate_doorbell", "", "Doorbell")?.main?.entityId,
        )
        assertNull(catalog.findLogicalCamera("camera.removed_doorbell", "", "Doorbell"))
    }

    @Test
    fun dropsPreviewEntityHomeAssistantNoLongerHas() {
        // The Frigate integration's 5.16 update removed its substream entities.
        val catalog = HomeAssistantCatalog(
            personSensors = emptyList(),
            cameras = listOf(camera("camera.driveway", "Driveway")),
        )

        val paired = catalog.pairStreams(config("camera.driveway", "camera.driveway_sub_2"))

        assertEquals("camera.driveway", paired.entityId)
        assertEquals("", paired.previewEntityId)
    }

    @Test
    fun pairsSubstreamsAddedBackAfterTheyWereDropped() {
        // Generic Camera entries for Frigate's substreams, named after the IP until renamed:
        // the friendly name alone is enough, even for the doorbell, whose main entity ID differs.
        val mains = mapOf(
            "camera.back_yard" to "Back Yard",
            "camera.whole_house_frigate_doorbell" to "Doorbell",
            "camera.driveway" to "Driveway",
            "camera.front_yard" to "Front Yard",
            "camera.front_yard_2" to "Front Yard 2",
            "camera.front_yard_light" to "Front Yard Light",
            "camera.under_deck" to "Under Deck",
        )
        val subs = mains.values.mapIndexed { index, name ->
            val suffix = if (index == 0) "" else "_${index + 1}"
            camera("camera.192_168_1_233$suffix", "$name Sub")
        }
        val catalog = HomeAssistantCatalog(
            personSensors = emptyList(),
            cameras = mains.map { (entityId, name) -> camera(entityId, name) } + subs,
        )

        val paired = mains.map { (entityId, name) ->
            catalog.pairStreams(config(entityId, previewEntityId = "").copy(name = name))
        }

        assertEquals(subs.map { it.entityId }, paired.map { it.previewEntityId })
        assertEquals(mains.keys.toList(), paired.map { it.entityId })
    }

    @Test
    fun keepsMissingPreviewEntityWhileHomeAssistantIsStarting() {
        val catalog = HomeAssistantCatalog(
            personSensors = emptyList(),
            cameras = listOf(camera("camera.driveway", "Driveway")),
            complete = false,
        )

        assertEquals(
            "camera.driveway_sub_2",
            catalog.pairStreams(config("camera.driveway", "camera.driveway_sub_2")).previewEntityId,
        )
    }

    @Test
    fun pairsSubstreamsAddedBackUnderFrigateStyleEntityIds() {
        val catalog = HomeAssistantCatalog(
            personSensors = emptyList(),
            cameras = listOf(
                camera("camera.whole_house_frigate_doorbell", "Doorbell"),
                camera("camera.doorbell_sub", "Doorbell Sub"),
                camera("camera.front_yard", "Front Yard"),
                camera("camera.front_yard_sub", "Front Yard Sub"),
                camera("camera.front_yard_2", "Front Yard 2"),
                camera("camera.front_yard_2_sub", "Front Yard 2 Sub"),
            ),
        )

        fun previewFor(entityId: String, name: String) =
            catalog.pairStreams(config(entityId, previewEntityId = "").copy(name = name)).previewEntityId

        assertEquals("camera.doorbell_sub", previewFor("camera.whole_house_frigate_doorbell", "Doorbell"))
        assertEquals("camera.front_yard_sub", previewFor("camera.front_yard", "Front Yard"))
        assertEquals("camera.front_yard_2_sub", previewFor("camera.front_yard_2", "Front Yard 2"))
    }

    @Test
    fun followsRenamedPreviewEntity() {
        val catalog = HomeAssistantCatalog(
            personSensors = emptyList(),
            cameras = listOf(camera("camera.driveway", "Driveway"), camera("camera.driveway_sub", "Driveway Sub")),
        )

        assertEquals(
            "camera.driveway_sub",
            catalog.pairStreams(config("camera.driveway", "camera.driveway_sub_2")).previewEntityId,
        )
    }

    @Test
    fun keepsChosenPreviewEntityNotNamedLikeASubstream() {
        val catalog = HomeAssistantCatalog(
            personSensors = emptyList(),
            cameras = listOf(camera("camera.driveway", "Driveway"), camera("camera.driveway_fluent", "Driveway Fluent")),
        )

        assertEquals(
            "camera.driveway_fluent",
            catalog.pairStreams(config("camera.driveway", "camera.driveway_fluent")).previewEntityId,
        )
    }

    @Test
    fun keepsMainEntityWhenChosenPreviewSortsAheadOfIt() {
        // "Front Low" isn't named like a substream, so it's a logical camera of its own, listed before "Porch".
        val catalog = HomeAssistantCatalog(
            personSensors = emptyList(),
            cameras = listOf(camera("camera.front_low", "Front Low"), camera("camera.porch", "Porch")),
        )

        val paired = catalog.pairStreams(config("camera.porch", "camera.front_low").copy(name = "Porch"))

        assertEquals("camera.porch", paired.entityId)
        assertEquals("camera.front_low", paired.previewEntityId)
    }

    @Test
    fun leavesCameraHomeAssistantDoesNotHaveAlone() {
        val catalog = HomeAssistantCatalog(personSensors = emptyList(), cameras = emptyList())
        val saved = config("camera.driveway", "camera.driveway_sub_2")

        assertEquals(saved, catalog.pairStreams(saved))
    }

    @Test
    fun keepsPrimaryCamerasAndNamesContainingSub() {
        assertFalse(camera("camera.doorbell_main", "Doorbell Main").isLikelyCameraSubstream())
        assertFalse(camera("camera.suburban_driveway", "Suburban Driveway").isLikelyCameraSubstream())
    }

    private fun config(entityId: String, previewEntityId: String) = CameraConfig(
        id = "driveway",
        name = "Driveway",
        entityId = entityId,
        previewEntityId = previewEntityId,
        rtspSecretKey = "",
    )

    private fun camera(entityId: String, name: String) = HomeAssistantEntityChoice(
        entityId = entityId,
        name = name,
        deviceClass = null,
    )
}
