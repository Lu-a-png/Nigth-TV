package tv.own.owntv.features.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.androidx.compose.koinViewModel
import tv.own.owntv.R
import tv.own.owntv.core.resolvers.receita.EstadoFonteResolvedor
import tv.own.owntv.core.resolvers.receita.ResolvedoresBaixaveis
import tv.own.owntv.core.settings.SettingsRepository
import tv.own.owntv.ui.components.OwnTVIcon
import tv.own.owntv.ui.components.TextInputDialog

/**
 * Ajustes > Resolvedores (grupo Fontes): endereço do índice, "Atualizar
 * agora", "Restaurar os do aplicativo" e a lista dos astros com a versão
 * em vigor de cada um — a tela de prova de que a receita nova chegou sem
 * compilar APK. Endereço vazio é o padrão da cópia pública: nada baixa e
 * as receitas embutidas valem. Importar receita manual não existe.
 */
class ResolvedoresViewModel(
    private val servico: ResolvedoresBaixaveis,
    private val settings: SettingsRepository,
) : ViewModel() {

    val endereco: StateFlow<String> = settings.enderecoResolvedores
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "")

    private val _fontes = MutableStateFlow<List<EstadoFonteResolvedor>>(emptyList())
    val fontes: StateFlow<List<EstadoFonteResolvedor>> = _fontes.asStateFlow()

    private val _resultado = MutableStateFlow<String?>(null)
    val resultado: StateFlow<String?> = _resultado.asStateFlow()

    private val _atualizando = MutableStateFlow(false)
    val atualizando: StateFlow<Boolean> = _atualizando.asStateFlow()

    init {
        recarregar()
        // Selo NOVO some na próxima abertura; esta visita mantém o dele.
        viewModelScope.launch { runCatching { withContext(Dispatchers.IO) { servico.marcarVistos() } } }
    }

    private fun recarregar() {
        viewModelScope.launch {
            // Estado lê e parseia as receitas em disco: fora da main,
            // senão abrir a tela durante uma atualização trava a UI.
            _fontes.value = runCatching {
                withContext(Dispatchers.IO) { servico.estadoFontes() }
            }.getOrDefault(emptyList())
            _resultado.value = runCatching {
                withContext(Dispatchers.IO) { servico.ultimoResultado() }
            }.getOrNull()
        }
    }

    fun salvarEndereco(novo: String) {
        viewModelScope.launch {
            settings.setEnderecoResolvedores(novo)
            if (novo.isNotBlank()) withContext(Dispatchers.IO) { servico.registrarEnderecoPadrao(novo) }
        }
    }

    fun atualizarAgora() {
        if (_atualizando.value) return
        _atualizando.value = true
        viewModelScope.launch {
            try {
                val atual = settings.currentEnderecoResolvedores()
                val resultado = servico.atualizar("padrao", atual)
                _resultado.value = resultado.resumo()
            } catch (e: Exception) {
                _resultado.value = e.message
            } finally {
                _atualizando.value = false
                recarregar()
            }
        }
    }

    fun restaurar() {
        viewModelScope.launch {
            runCatching { servico.restaurar() }
            recarregar()
        }
    }
}

@Composable
fun ResolvedoresSettingsScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val vm: ResolvedoresViewModel = koinViewModel()
    val endereco by vm.endereco.collectAsStateWithLifecycle()
    val fontes by vm.fontes.collectAsStateWithLifecycle()
    val resultado by vm.resultado.collectAsStateWithLifecycle()
    val atualizando by vm.atualizando.collectAsStateWithLifecycle()
    var editandoEndereco by remember { mutableStateOf(false) }
    val rowsFocus = remember { FocusRequester() }
    val enderecoFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { rowsFocus.requestFocus() } }

    StageFullPage(
        parents = listOf(stringResource(R.string.settings_group_sources)),
        title = stringResource(R.string.night_resolvers),
        count = pluralStringResource(R.plurals.settings_setting_count, fontes.size, fontes.size),
        onBack = onBack,
        modifier = modifier,
        rowsFocus = rowsFocus,
    ) {
        val enderecoTitulo = stringResource(R.string.night_resolvers_address)
        val enderecoValor = SettingValue.Opens(
            endereco.ifBlank { stringResource(R.string.night_resolvers_address_empty) },
        )
        StageSettingRow(
            icon = OwnTVIcon.PLAYLIST,
            title = enderecoTitulo,
            desc = stringResource(R.string.night_resolvers_description),
            value = enderecoValor,
            onClick = { editandoEndereco = true },
            modifier = Modifier.focusRequester(enderecoFocus),
            help = settingHelp(null, enderecoTitulo, resultado.orEmpty(), enderecoValor, pinnable = false),
        )
        val atualizarTitulo = stringResource(
            if (atualizando) R.string.night_resolvers_updating
            else R.string.night_resolvers_update_now,
        )
        StageSettingRow(
            icon = OwnTVIcon.DOWNLOADS,
            title = atualizarTitulo,
            desc = resultado,
            value = SettingValue.Action(atualizarTitulo),
            onClick = { vm.atualizarAgora() },
            enabled = !atualizando,
            help = settingHelp(null, atualizarTitulo, resultado.orEmpty(), null, pinnable = false),
        )
        val restaurarTitulo = stringResource(R.string.night_resolvers_restore)
        StageSettingRow(
            icon = OwnTVIcon.SPARKLE,
            title = restaurarTitulo,
            desc = stringResource(R.string.night_resolvers_restore_desc),
            value = SettingValue.Action(restaurarTitulo),
            onClick = { vm.restaurar() },
            help = settingHelp(
                null, restaurarTitulo,
                stringResource(R.string.night_resolvers_restore_desc),
                null, pinnable = false,
            ),
        )

        StageSettingsHeading(stringResource(R.string.night_resolvers_sources), fontes.size)
        for (fonte in fontes) {
            val versao = stringResource(
                if (fonte.baixada) R.string.night_resolvers_version_downloaded
                else R.string.night_resolvers_version_app,
                fonte.versaoAtual,
            )
            val titulo = if (fonte.novo) {
                fonte.astro + " · " + stringResource(R.string.night_resolvers_new)
            } else {
                fonte.astro
            }
            StageSettingRow(
                icon = OwnTVIcon.SPARKLE,
                title = titulo,
                desc = fonte.aviso ?: versao,
                value = SettingValue.Choice(versao),
                onClick = {},
                help = settingHelp(null, fonte.astro, fonte.aviso ?: versao, null, pinnable = false),
            )
        }
    }

    if (editandoEndereco) {
        TextInputDialog(
            title = stringResource(R.string.night_resolvers_address),
            initial = endereco,
            label = stringResource(R.string.night_resolvers_address_hint),
            hint = stringResource(R.string.night_resolvers_address_hint),
            onConfirm = { vm.salvarEndereco(it); editandoEndereco = false },
            onDismiss = { editandoEndereco = false },
        )
    }
}
