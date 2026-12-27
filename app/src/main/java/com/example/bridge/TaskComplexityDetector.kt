package com.example.bridge

/**
 * Heuristic front-door router for compound requests.
 *
 * It deliberately favors a plan when a request contains multiple actions or
 * explicit sequencing. Simple chat, a single URL, and arithmetic stay on the
 * fast path in AgentBridge.
 */
internal object TaskComplexityDetector {
    private val explicitIndicators = listOf(
        "investiga y", "busca y", "compara", "analiza y", "averigua y",
        "prepara un informe", "elabora un informe", "planifica y",
        "paso a paso", "varias fuentes", "cruza la información",
        "y luego", "después", "despues", "a continuación", "a continuacion",
        "por último", "por ultimo", "al final", "además", "ademas",
        "también", "tambien", "primero", "posteriormente",
        "crea y", "genera y", "descarga y", "busca, analiza",
        "investiga, compara", "revisa y corrige", "diseña y desarrolla",
    )

    private val actionPattern = Regex(
        "\\b(busca|buscar|investiga|investigar|analiza|analizar|compara|comparar|" +
            "crea|crear|genera|generar|descarga|descargar|instala|instalar|" +
            "convierte|conviértelo|convertir|traduce|traducir|resume|resumir|verifica|verificar|" +
            "corrige|corregir|publica|publicar|envía|envia|enviar)\\b"
    )

    fun requiresPlan(text: String): Boolean {
        val normalized = text.trim().lowercase()
        if (normalized.isBlank()) return false
        if (explicitIndicators.any(normalized::contains)) return true

        // Two or more distinct action clauses joined by a conjunction/separator
        // are likely compound tasks even if the user did not use a canned phrase.
        val actions = actionPattern.findAll(normalized).count()
        val hasConnector = Regex("\\b(y|luego|después|despues|además|ademas)\\b|[,;]")
            .containsMatchIn(normalized)
        return actions >= 2 && hasConnector
    }
}
