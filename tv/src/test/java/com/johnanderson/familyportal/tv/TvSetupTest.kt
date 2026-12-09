package com.johnanderson.familyportal.tv

import com.johnanderson.familyportal.ha.HomeAssistantEntityChoice
import com.johnanderson.familyportal.tv.ui.TvChoice
import com.johnanderson.familyportal.tv.ui.doorbellSensorChoices
import org.junit.Assert.assertEquals
import org.junit.Test

class TvSetupTest {

    @Test
    fun doorbellSensorsListPersonSensorsFirst() {
        val choices = doorbellSensorChoices(
            listOf(
                sensor("binary_sensor.doorbell_car_occupancy", "Doorbell Car Occupancy"),
                sensor("binary_sensor.doorbell_person_occupancy", "Doorbell Person Occupancy"),
                sensor("binary_sensor.hallway_motion", "Hallway Motion"),
                sensor("binary_sensor.porch_person", "Porch"),
            ),
        )

        assertEquals(
            listOf(
                TvChoice("", "Off"),
                TvChoice(
                    "binary_sensor.doorbell_person_occupancy",
                    "Doorbell Person Occupancy",
                    "binary_sensor.doorbell_person_occupancy",
                    "Person sensors",
                ),
                TvChoice("binary_sensor.porch_person", "Porch", "binary_sensor.porch_person", "Person sensors"),
                TvChoice(
                    "binary_sensor.doorbell_car_occupancy",
                    "Doorbell Car Occupancy",
                    "binary_sensor.doorbell_car_occupancy",
                    "Other sensors",
                ),
                TvChoice("binary_sensor.hallway_motion", "Hallway Motion", "binary_sensor.hallway_motion", "Other sensors"),
            ),
            choices,
        )
    }

    @Test
    fun doorbellSensorsOfferOffWhenHomeAssistantHasNone() {
        assertEquals(listOf(TvChoice("", "Off")), doorbellSensorChoices(emptyList()))
    }

    private fun sensor(entityId: String, name: String) =
        HomeAssistantEntityChoice(entityId = entityId, name = name, deviceClass = "occupancy")
}
