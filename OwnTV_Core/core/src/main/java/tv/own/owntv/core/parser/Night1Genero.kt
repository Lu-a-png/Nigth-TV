package tv.own.owntv.core.parser

import java.text.Normalizer
import java.util.Locale

/**
 * A categoria única de um filme/série Night1 a partir dos gêneros declarados.
 *
 * Geradores reais emitem a lista inteira (`genero: História, Guerra, Thriller`)
 * e o modelo de categorias do app guarda UMA categoria por título — usar a
 * string toda como grupo criava uma categoria por combinação, quase sempre
 * com 1 título só. A regra é a do dono da lista: vale o gênero mais
 * específico/geral do título, nesta prioridade (maior primeiro):
 *
 * Adulto > Terror > Ficção Científica > Fantasia > Faroeste > Guerra >
 * Animação > Documentário > Biografia > História > Musical > Música >
 * Esporte > Reality > Game Show > Talk Show > Notícias > Mistério >
 * Suspense > Crime > Romance > Família > Comédia > Aventura > Ação > Drama
 *
 * (animação que também é comédia entra em Animação, porque é desenho.)
 * Adulto no topo garante que título adulto nunca cai numa categoria comum —
 * e "Adulto" é nome que o classificador de controle parental reconhece, então
 * o modo kids esconde a pasta inteira.
 *
 * Sinônimos óbvios PT/EN são reconhecidos sem acento/caixa (`Animation` →
 * Animação, `Sci-Fi` → Ficção Científica, `Thriller` → Suspense) e a categoria
 * exibida é o nome canônico da lista acima. Gênero fora da lista não é
 * inventado nem descartado: sozinho, vira a categoria com o nome declarado;
 * acompanhado de um conhecido, perde para ele. Sem gênero declarado, o título
 * cai em [SEM_CATEGORIA] — uma pasta só, nunca categoria derivada de letra,
 * título ou ano.
 */
object Night1Genero {

    /** Pasta única dos filmes/séries sem gênero declarado. */
    const val SEM_CATEGORIA = "Sem categoria"

    /** Nome canônico → formas aceitas (já normalizadas: minúsculas, sem acento). */
    private val PRIORIDADE: List<Pair<String, List<String>>> = listOf(
        "Adulto" to listOf(
            "adulto", "adultos", "adult", "adults", "+18", "18+", "xxx",
            "erotico", "erotica", "eroticos", "eroticas", "erotic",
            "pornografia", "pornography", "porno", "porn", "sexo", "sex", "sexy",
        ),
        "Terror" to listOf("terror", "horror"),
        "Ficção Científica" to listOf("ficcao cientifica", "sci fi", "scifi", "science fiction"),
        "Fantasia" to listOf("fantasia", "fantasy"),
        "Faroeste" to listOf("faroeste", "western", "velho oeste"),
        "Guerra" to listOf("guerra", "war"),
        "Animação" to listOf("animacao", "animation", "desenho animado", "desenho"),
        "Documentário" to listOf("documentario", "documentary"),
        "Biografia" to listOf("biografia", "biography", "biopic"),
        "História" to listOf("historia", "history", "historico", "historical"),
        "Musical" to listOf("musical"),
        "Música" to listOf("musica", "music"),
        "Esporte" to listOf("esporte", "esportes", "sport", "sports"),
        "Reality" to listOf("reality", "reality show", "reality tv"),
        "Game Show" to listOf("game show", "gameshow"),
        "Talk Show" to listOf("talk show", "talkshow"),
        "Notícias" to listOf("noticias", "noticia", "news", "jornalismo"),
        "Mistério" to listOf("misterio", "mystery"),
        "Suspense" to listOf("suspense", "thriller"),
        "Crime" to listOf("crime", "policial"),
        "Romance" to listOf("romance"),
        "Família" to listOf("familia", "familiar", "family"),
        "Comédia" to listOf("comedia", "comedy"),
        "Aventura" to listOf("aventura", "adventure"),
        "Ação" to listOf("acao", "action"),
        "Drama" to listOf("drama"),
    )

    /** Forma normalizada → (prioridade, nome canônico). Menor prioridade vence. */
    private val CONHECIDOS: Map<String, Pair<Int, String>> =
        PRIORIDADE.flatMapIndexed { prioridade, (canonico, formas) ->
            formas.map { it to (prioridade to canonico) }
        }.toMap()

    /**
     * A categoria do bloco a partir do valor bruto de `genero:`/`categoria:`
     * (lista separada por vírgula ou ponto e vírgula), ou [SEM_CATEGORIA]
     * quando nada foi declarado.
     */
    fun categoria(bruto: String?): String {
        val declarados = bruto.orEmpty().split(',', ';')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (declarados.isEmpty()) return SEM_CATEGORIA
        // Menor prioridade vence; desconhecido fica depois de Drama e, entre
        // desconhecidos (ou empate), vale a ordem declarada.
        return declarados
            .map { declarado ->
                val conhecido = CONHECIDOS[normalizar(declarado)]
                (conhecido?.first ?: Int.MAX_VALUE) to (conhecido?.second ?: declarado)
            }
            .minByOrNull { it.first }!!
            .second
    }

    /** Minúsculas, sem acento, hífen vira espaço: "Sci-Fi" e "ficção" casam. */
    private fun normalizar(token: String): String =
        Normalizer.normalize(token.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace('-', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()
}
