package com.example.bridge

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskComplexityDetectorTest {
    @Test fun detectsExplicitCompoundRequests() {
        assertTrue(TaskComplexityDetector.requiresPlan("Investiga y compara tres alternativas"))
        assertTrue(TaskComplexityDetector.requiresPlan("Prepara un informe con varias fuentes"))
        assertTrue(TaskComplexityDetector.requiresPlan("Primero busca información y después resume"))
    }

    @Test fun detectsUnscriptedActionChains() {
        assertTrue(TaskComplexityDetector.requiresPlan("Busca proveedores, compara precios y recomienda uno"))
        assertTrue(TaskComplexityDetector.requiresPlan("Descarga el archivo y conviértelo a PDF"))
    }

    @Test fun keepsSimpleRequestsOnFastPath() {
        assertFalse(TaskComplexityDetector.requiresPlan("Hola, ¿cómo estás?"))
        assertFalse(TaskComplexityDetector.requiresPlan("¿Qué significa autonomía?"))
        assertFalse(TaskComplexityDetector.requiresPlan("25 * 40"))
        assertFalse(TaskComplexityDetector.requiresPlan("Busca información sobre Kotlin"))
    }
}
