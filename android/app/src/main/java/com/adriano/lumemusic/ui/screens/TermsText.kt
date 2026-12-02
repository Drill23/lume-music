package com.adriano.lumemusic.ui.screens

import com.adriano.lumemusic.i18n.N

// GERADO a partir de legal/termos-de-uso.md (texto oficial). Cada título/parágrafo/item é uma chave de tradução (N); mostre com L(...).

/** Parágrafo dos termos; [bullet] = item de lista (o marcador "•" é desenhado pela tela). */
internal class TermsPara(val text: String, val bullet: Boolean = false)

/** Textos oficiais do aviso de primeira abertura e dos Termos de Uso completos. */
internal object TermsText {
    val UPDATED = N("Última atualização: 1º de dezembro de 2026")
    val SHORT_TITLE = N("Antes de começar")
    val SHORT_PARAGRAPHS: List<String> = listOf(
        N("O Lume Music é um player de música para uso pessoal. Ele não hospeda, não vende e não distribui músicas: apenas organiza e reproduz conteúdo que já está disponível publicamente na internet ou que você mesmo adiciona."),
        N("O Lume Music é um projeto independente. Não tem vínculo, parceria, patrocínio nem aprovação de nenhuma plataforma de vídeo, streaming, gravadora ou empresa de tecnologia."),
        N("Você é responsável pelo que escuta, baixa ou guarda no app e deve respeitar os direitos autorais e as leis do seu país.")
    )
    val ACCEPT_BUTTON = N("Entendi, estou ciente")
    val FULL_LINK = N("Ler os Termos de Uso completos")
    val FULL_TITLE = N("Termos de Uso e Aviso Legal")
    val CLOSING = N("Ao tocar em \"Entendi, estou ciente\" ou continuar usando o Lume Music, você concorda com estes Termos de Uso.")

    val SECTIONS: List<Pair<String, List<TermsPara>>> = listOf(
        N("1. O que é o Lume Music") to listOf(
            TermsPara(N("O Lume Music é um aplicativo independente de reprodução de música (media player) voltado exclusivamente para uso pessoal, privado e não comercial. Ele atua como uma interface e ferramenta de reprodução: organiza sua biblioteca, suas listas e preferências de áudio (como equalizador, visualizadores, Modo Carro, Karaokê e Cartões Stories), exibe metadados públicos de músicas, artistas e álbuns, conecta você a emissoras de rádio públicas e reproduz arquivos ou fluxos de áudio acessíveis publicamente na internet."))
        ),
        N("2. Sem vínculo com outras empresas") to listOf(
            TermsPara(N("O Lume Music não é afiliado, associado, autorizado, patrocinado nem endossado por YouTube, Google, Apple, Spotify, Deezer, Radio Browser, gravadoras, editoras, emissoras de rádio ou qualquer outra empresa ou plataforma de música, vídeo ou tecnologia. Nomes, logotipos e marcas de terceiros que eventualmente apareçam (por exemplo, nos dados de uma faixa, em estações de rádio ou ao importar uma playlist sua) pertencem aos seus respectivos titulares e são exibidos apenas em caráter informativo para identificar a origem dos dados."))
        ),
        N("3. Nós não hospedamos músicas") to listOf(
            TermsPara(N("O Lume Music não armazena, não hospeda, não indexa em servidores próprios para redistribuição, não vende e não comercializa fonogramas, arquivos de áudio ou catálogos musicais. Metadados, capas, letras e informações provêm de bases públicas e catálogos de terceiros. Da mesma forma, transmissões de rádio ao vivo são obtidas do diretório aberto e colaborativo Radio Browser (radio-browser.info) e reproduzidas diretamente a partir dos servidores de cada emissora. O aplicativo não remove nem contorna mecanismos de proteção tecnológica de conteúdo pago (DRM)."))
        ),
        N("4. Sua responsabilidade e uso pessoal") to listOf(
            TermsPara(N("Ao instalar e usar o Lume Music, você declara e concorda que:")),
            TermsPara(N("utilizará o aplicativo exclusivamente para fins pessoais, privados e não comerciais;"), true),
            TermsPara(N("é o único responsável pelo conteúdo que pesquisa, reproduz, importa, salva para ouvir sem internet ou compartilha (incluindo imagens geradas pelo Cartão Stories);"), true),
            TermsPara(N("respeitará os direitos autorais, os direitos conexos, os termos de uso das plataformas ou emissoras de origem e a legislação vigente no seu país;"), true),
            TermsPara(N("não utilizará o aplicativo para redistribuir, revender, exibir ou transmitir publicamente conteúdo protegido por direitos autorais."), true),
            TermsPara(N("Arquivos salvos para reprodução sem internet permanecem armazenados apenas localmente no seu aparelho, para uso estritamente pessoal. Links e QR Codes de fila compartilhada (Fila Jam) transportam apenas metadados básicos (como título, artista e identificador), nunca arquivos de áudio."))
        ),
        N("5. Pagamento pela licença do software") to listOf(
            TermsPara(N("Qualquer valor pago no Lume Music (como o acesso Vitalício em pagamento único) remunera exclusivamente o desenvolvimento, o licenciamento de uso do software (aplicativo, interface, recursos de áudio, visualizadores, atualizações e manutenção técnica). Esse pagamento não representa, em hipótese alguma, a compra, o aluguel, a assinatura ou o licenciamento de músicas, álbuns, letras, transmissões de rádio ou qualquer catálogo de terceiros.")),
            TermsPara(N("O acesso Vitalício é pessoal, intransferível a terceiros e válido enquanto o aplicativo estiver mantido e disponível, para uso em um aparelho ativo por vez (com transferência entre aparelhos do mesmo usuário permitida pelo app). Conforme o Código de Defesa do Consumidor (art. 49), você pode solicitar o cancelamento e reembolso integral em até 7 dias corridos após a compra, entrando em contato pelo canal oficial de suporte (GitHub Issues do projeto)."))
        ),
        N("6. Conteúdo de terceiros, rádios e disponibilidade") to listOf(
            TermsPara(N("Como faixas, metadados, letras e transmissões de rádio ao vivo vêm de fontes públicas e servidores de terceiros, qualquer item ou emissora pode ficar indisponível, mudar de endereço, exibir anúncios próprios da emissora ou ser removido a qualquer momento, sem aviso prévio. O Lume Music não controla e não garante a disponibilidade contínua, a qualidade de transmissão nem a exatidão de conteúdos e informações de terceiros."))
        ),
        N("7. Direitos autorais e canal de remoção") to listOf(
            TermsPara(N("Respeitamos os direitos de propriedade intelectual de artistas, autores, gravadoras, editoras e emissoras (inclusive nos termos da Lei nº 9.610/1998 e normas internacionais aplicáveis). Se você é titular de direitos — ou representante legalmente autorizado — e acredita que algum item, metadado, letra ou estação de rádio exibido pelo aplicativo viola seus direitos, envie uma notificação pelo canal oficial GitHub Issues do projeto (github.com/Drill23/lume-music/issues) informando:")),
            TermsPara(N("sua identificação e comprovação de titularidade ou representação;"), true),
            TermsPara(N("a identificação precisa do item, link ou estação contestada;"), true),
            TermsPara(N("os motivos da solicitação."), true),
            TermsPara(N("Como o aplicativo não hospeda os arquivos de áudio nem os streams, a remoção definitiva deve ser solicitada também à plataforma ou emissora de origem; ainda assim, analisaremos prontamente a solicitação e, quando cabível, aplicaremos o bloqueio da exibição daquele item no aplicativo."))
        ),
        N("8. Privacidade, câmera e LGPD") to listOf(
            TermsPara(N("O Lume Music é mantido por Demerzel Studio (A.A) e não vende seus dados pessoais. Sua biblioteca, playlists, favoritos, histórico local e preferências ficam armazenados no próprio aparelho.")),
            TermsPara(N("Para gerenciar o acesso, o teste grátis, a transferência de aparelho e a proteção contra fraudes ou abusos (execução de contrato e legítimo interesse), tratamos apenas um identificador técnico do aparelho, hash de hardware/IP, dados básicos do pedido de pagamento e hashes do PIN e da pergunta de recuperação. O backup da biblioteca na nuvem e integrações opcionais só funcionam se você ativar expressamente (mediante consentimento).")),
            TermsPara(N("Uso da câmera: quando você autoriza o acesso à câmera para usar o leitor de QR Code da Fila compartilhada, o processamento ocorre 100% localmente no seu aparelho apenas para decodificar o QR Code. Nenhuma foto, vídeo ou imagem da câmera é gravada, armazenada ou enviada a servidores.")),
            TermsPara(N("Você pode solicitar acesso, correção ou exclusão dos seus dados a qualquer momento pelo GitHub Issues do projeto, conforme a LGPD (Lei nº 13.709/2018)."))
        ),
        N("9. Modo Carro e segurança no trânsito") to listOf(
            TermsPara(N("O Modo Carro existe apenas como uma interface simplificada com botões maiores para facilitar a visualização quando o aparelho estiver fixado em suporte adequado ou operado por um passageiro. Nunca manuseie ou digite no aparelho enquanto dirige. Você é o único responsável por respeitar o Código de Trânsito Brasileiro e as leis de trânsito locais e manter atenção total à via. Os desenvolvedores não se responsabilizam por multas, infrações ou acidentes decorrentes do uso do aplicativo durante a condução de veículos."))
        ),
        N("10. Isenção de garantias e limitação de responsabilidade") to listOf(
            TermsPara(N("O conteúdo, as letras, as estações de rádio e os catálogos de terceiros são exibidos \"no estado em que se encontram\", sem garantias de disponibilidade, continuidade ou exatidão. Na máxima extensão permitida pela lei — e sem prejuízo das garantias legais previstas no Código de Defesa do Consumidor quanto ao software —, os desenvolvedores não respondem por danos diretos ou indiretos decorrentes de serviços de terceiros, indisponibilidade de fontes externas nem pelo uso que cada pessoa faz do conteúdo que escuta, baixa ou compartilha."))
        ),
        N("11. Mudanças nestes termos") to listOf(
            TermsPara(N("Estes termos podem ser atualizados para refletir novos recursos ou adequações legais. A versão mais recente fica sempre disponível no site oficial e no aplicativo (Ajustes › Termos de Uso). Em mudanças relevantes, avisaremos no próprio aplicativo antes ou ao entrarem em vigor."))
        ),
        N("12. Lei aplicável") to listOf(
            TermsPara(N("Estes termos seguem as leis da República Federativa do Brasil, sem prejuízo dos direitos garantidos ao consumidor pela legislação do país onde você mora."))
        )
    )
}
