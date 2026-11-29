package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.model.BooleanMode
import com.example.model.ParametricKind
import com.example.model.PartGeometry
import com.example.model.PrimitiveKind
import com.example.viewmodel.StudioViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StudioViewModelTest {

    private fun vm() = StudioViewModel(ApplicationProvider.getApplicationContext<Application>())

    @Test
    fun switchingGeneratorKeepsUserPrimitivesAndHoles() {
        val vm = vm()
        vm.setPendingPrimitiveMode(BooleanMode.HOLE)
        vm.addPrimitive(PrimitiveKind.CYLINDER)
        vm.selectParametricKind(ParametricKind.PROJECT_BOX)

        val parts = vm.uiState.value.parts
        assertEquals(2, parts.size)
        assertTrue(parts.any { it.geometry is PartGeometry.ProjectBox })
        assertTrue(parts.any { it.mode == BooleanMode.HOLE && it.geometry is PartGeometry.PrimitiveCylinder })
        assertTrue(parts.none { it.geometry is PartGeometry.LBracket })
    }

    @Test
    fun movingASliderWhileAHoleIsSelectedEditsTheBracketNotTheScene() {
        val vm = vm()
        vm.setPendingPrimitiveMode(BooleanMode.HOLE)
        vm.addPrimitive(PrimitiveKind.BOX) // becomes the selected part
        vm.updateLBracket { it.copy(legAMm = 90f) }

        val parts = vm.uiState.value.parts
        assertEquals(2, parts.size)
        assertEquals(90f, (parts.first { it.geometry is PartGeometry.LBracket }.geometry as PartGeometry.LBracket).legAMm)
    }

    @Test
    fun choosingHoleForNewShapesDoesNotConvertTheSelectedPart() {
        val vm = vm()
        vm.setPendingPrimitiveMode(BooleanMode.HOLE)
        assertTrue(vm.uiState.value.parts.all { it.mode == BooleanMode.SOLID })
    }
}
