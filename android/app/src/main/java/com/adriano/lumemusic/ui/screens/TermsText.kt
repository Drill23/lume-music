package com.adriano.lumemusic.ui.screens

import com.adriano.lumemusic.i18n.N

// GERADO a partir de legal/termos-de-uso.md (texto oficial). Cada título/parágrafo/item é uma chave de tradução (N); mostre com L(...).

/** Parágrafo dos termos; [bullet] = item de lista (o marcador "•" é desenhado pela tela). */
internal class TermsPara(val text: String, val bullet: Boolean = false)

/** Textos oficiais do aviso de primeira abertura e dos Termos de Uso completos. */
internal object TermsText {
    val UPDATED = N("Última atualização: 28 de novembro de 2026")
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
            TermsPara(N("O Lume Music é um aplicativo independente de reprodução de música para uso pessoal e não comercial. Ele funciona como uma ferramenta: organiza sua biblioteca, mostra informações públicas sobre músicas, artistas e álbuns e reproduz áudio a partir de fontes que já estão acessíveis publicamente na internet."))
        ),
        N("2. Sem vínculo com outras empresas") to listOf(
            TermsPara(N("O Lume Music não é afiliado, associado, autorizado, patrocinado nem endossado por YouTube, Google, Apple, Spotify, Deezer, gravadoras, editoras ou qualquer outra empresa ou plataforma de música, vídeo ou tecnologia. Nomes e marcas de terceiros que eventualmente apareçam (por exemplo, nos dados de uma música ou ao importar uma playlist sua) pertencem aos seus donos e são citados apenas para identificar a origem da informação."))
        ),
        N("3. Nós não hospedamos músicas") to listOf(
            TermsPara(N("O Lume Music não armazena, não hospeda, não vende e não distribui arquivos de música em servidores próprios. Capas, letras, listas e informações vêm de catálogos e bases de dados públicos. O app não remove nem contorna proteções de conteúdo pago (DRM)."))
        ),
        N("4. Sua responsabilidade") to listOf(
            TermsPara(N("Ao usar o Lume Music, você declara que:")),
            TermsPara(N("vai usá-lo apenas para fins pessoais, privados e não comerciais;"), true),
            TermsPara(N("é o único responsável pelo conteúdo que escuta, salva, baixa para ouvir sem internet ou importa para o app;"), true),
            TermsPara(N("vai respeitar os direitos autorais, os termos das plataformas de origem e as leis do seu país;"), true),
            TermsPara(N("não vai usar o app para redistribuir, revender, transmitir publicamente ou compartilhar conteúdo protegido."), true),
            TermsPara(N("Músicas salvas para ouvir sem internet ficam apenas no seu aparelho, para seu uso pessoal."))
        ),
        N("5. Pagamento de acesso") to listOf(
            TermsPara(N("O valor pago no Lume Music (como o acesso Vitalício) remunera o uso do software, seus recursos e sua manutenção. Ele não é a compra, o aluguel nem a licença de nenhuma música, álbum ou conteúdo de terceiros. O acesso Vitalício vale enquanto o aplicativo estiver mantido e disponível, para uso em um aparelho ativo por vez (com transferência permitida pelo app). Conforme o Código de Defesa do Consumidor (art. 49), você pode pedir o cancelamento e reembolso integral em até 7 dias corridos após a compra, entrando em contato pelo canal oficial de suporte (GitHub Issues do projeto)."))
        ),
        N("6. Conteúdo de terceiros e disponibilidade") to listOf(
            TermsPara(N("Como o conteúdo vem de fontes públicas de terceiros, alguma música pode ficar indisponível, mudar ou ser removida a qualquer momento, sem aviso. O Lume Music não garante a disponibilidade, a qualidade nem a exatidão de conteúdos e informações de terceiros."))
        ),
        N("7. Direitos autorais") to listOf(
            TermsPara(N("Se você é titular de direitos e acredita que algum conteúdo exibido pelo app viola seus direitos, entre em contato pelo GitHub Issues do projeto (github.com/Drill23/lume-music/issues), informando sua identificação e o item específico. Como o app não hospeda conteúdo, a remoção deve ser pedida também na fonte original; mesmo assim, vamos analisar e, quando cabível, bloquear a exibição daquele item no app."))
        ),
        N("8. Privacidade") to listOf(
            TermsPara(N("O Lume Music é mantido por Demerzel Studio (A.A) e não vende seus dados. O app guarda no próprio aparelho sua biblioteca, playlists e preferências. Para controlar o acesso, o teste grátis e a segurança contra abusos (execução de contrato e legítimo interesse), tratamos um identificador do aparelho, hash de hardware/IP, dados do pedido de pagamento e hashes do PIN e da pergunta de recuperação. O backup da biblioteca na nuvem e a integração com serviços de histórico de reprodução só funcionam se você ativar (mediante consentimento). Você pode solicitar acesso, correção ou exclusão dos seus dados pelo GitHub Issues do projeto, conforme a LGPD (Lei nº 13.709/2018)."))
        ),
        N("9. Isenção de garantias e limitação de responsabilidade") to listOf(
            TermsPara(N("O conteúdo e os catálogos de terceiros são exibidos \"no estado em que se encontram\", sem garantias de disponibilidade ou exatidão. Na máxima extensão permitida pela lei — e sem prejuízo das garantias legais previstas no Código de Defesa do Consumidor quanto ao software —, os desenvolvedores não respondem por danos decorrentes de serviços de terceiros nem pelo uso que cada pessoa faz do conteúdo que escuta, baixa ou compartilha."))
        ),
        N("10. Mudanças nestes termos") to listOf(
            TermsPara(N("Estes termos podem ser atualizados. A versão mais recente fica sempre disponível no app (Ajustes › Termos de Uso) e no site oficial. Em mudanças relevantes, avisaremos no próprio aplicativo antes ou ao entrarem em vigor."))
        ),
        N("11. Lei aplicável") to listOf(
            TermsPara(N("Estes termos seguem as leis da República Federativa do Brasil, sem prejuízo dos direitos garantidos ao consumidor pela legislação do país onde você mora."))
        )
    )
}
