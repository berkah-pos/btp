package id.berkahtigaputeri.basicpos.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PosNavigationSelectionTest {

    @Test
    fun everyPrimaryDestinationSelectsItself() {
        val primaryRoutes = listOf(
            PosRoute.DASHBOARD,
            PosRoute.PRODUCTS,
            PosRoute.CASHIER,
            PosRoute.TRANSACTIONS,
            PosRoute.SETTINGS
        )

        primaryRoutes.forEach { route ->
            assertEquals(route, selectedPrimaryNavigationRoute(route))
        }
    }

    @Test
    fun secondaryDestinationsSelectTheirEstablishedParent() {
        assertEquals(
            PosRoute.PRODUCTS,
            selectedPrimaryNavigationRoute(PosRoute.PURCHASES)
        )
        assertEquals(
            PosRoute.TRANSACTIONS,
            selectedPrimaryNavigationRoute(PosRoute.QRIS_RECONCILIATION)
        )
        assertEquals(
            PosRoute.DASHBOARD,
            selectedPrimaryNavigationRoute(PosRoute.FINANCE)
        )
        assertEquals(
            PosRoute.DASHBOARD,
            selectedPrimaryNavigationRoute(PosRoute.PROFIT_INTELLIGENCE)
        )
    }

    @Test
    fun unknownOrMissingRouteDoesNotSelectAnUnrelatedTab() {
        assertNull(selectedPrimaryNavigationRoute(null))
        assertNull(selectedPrimaryNavigationRoute("unknown-destination"))
    }
}
