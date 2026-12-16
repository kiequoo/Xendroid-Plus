package xendroid.compose.ui.x360

import org.junit.Assert.assertEquals
import org.junit.Test

class X360TextTest {
    @Test
    fun titledKeepsPortuguesePrepositionsAndConnectorsLowercase() {
        assertEquals("Jogos e Apps", "jogos e apps".titled())
        assertEquals("Dados dos Jogos", "dados dos jogos".titled())
        assertEquals("Capas das Pastas", "capas das pastas".titled())
        assertEquals("Jogar com Amigos", "jogar com amigos".titled())
        assertEquals("Entrar por Código", "entrar por código".titled())
        assertEquals("Jogos sem Arte", "jogos sem arte".titled())
        assertEquals("Capas para Todos", "capas para todos".titled())
        assertEquals("Escolher uma Capa", "escolher uma capa".titled())
        assertEquals("Uma Opção", "uma opção".titled())
    }

    @Test
    fun titledKeepsEnglishConnectorsLowercase() {
        assertEquals("Games & Apps", "games & apps".titled())
        assertEquals("Sign in or Out", "sign in or out".titled())
        assertEquals("For All Games", "for all games".titled())
    }
}
