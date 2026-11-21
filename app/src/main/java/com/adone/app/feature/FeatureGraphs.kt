package com.adone.app.feature

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import com.adone.app.feature.finance.financeGraph
import com.adone.app.feature.health.healthGraph
import com.adone.app.feature.habits.habitsGraph
import com.adone.app.feature.calendar.calendarGraph
import com.adone.app.feature.knowledge.knowledgeGraph
import com.adone.app.feature.journal.journalGraph
import com.adone.app.feature.vault.vaultGraph
import com.adone.app.feature.relationships.relationshipsGraph
import com.adone.app.feature.vehicle.vehicleGraph
import com.adone.app.feature.shopping.shoppingGraph
import com.adone.app.feature.travel.travelGraph
import com.adone.app.feature.assistant.assistantGraph
import com.adone.app.feature.safety.safetyGraph
import com.adone.app.feature.wellbeing.wellbeingGraph
import com.adone.app.feature.upi.upiGraph
import com.adone.app.feature.receipts.receiptsGraph
import com.adone.app.feature.authenticator.authenticatorGraph
import com.adone.app.feature.wallet.walletGraph
import com.adone.app.feature.scanner.scannerGraph
import com.adone.app.feature.pdftools.pdftoolsGraph
import com.adone.app.feature.imagetools.imagetoolsGraph
import com.adone.app.feature.recorder.recorderGraph
import com.adone.app.feature.weather.weatherGraph
import com.adone.app.feature.places.placesGraph

/** Registers the navigation graph of every feature module. */
fun NavGraphBuilder.featureGraphs(nav: NavHostController) {
    financeGraph(nav)
    healthGraph(nav)
    habitsGraph(nav)
    calendarGraph(nav)
    knowledgeGraph(nav)
    journalGraph(nav)
    vaultGraph(nav)
    relationshipsGraph(nav)
    vehicleGraph(nav)
    shoppingGraph(nav)
    travelGraph(nav)
    assistantGraph(nav)
    safetyGraph(nav)
    wellbeingGraph(nav)
    upiGraph(nav)
    receiptsGraph(nav)
    authenticatorGraph(nav)
    walletGraph(nav)
    scannerGraph(nav)
    pdftoolsGraph(nav)
    imagetoolsGraph(nav)
    recorderGraph(nav)
    weatherGraph(nav)
    placesGraph(nav)
}
