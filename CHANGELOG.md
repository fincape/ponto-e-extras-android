# Changelog — Ponto e Extras

Registo das versões da app Android. Só as alterações de **funcionalidades**
importantes; afinações de aspeto e correções internas ficam de fora.

- **Versão atual:** 6.0.7 (versionCode 80)
- **Formato do APK:** `PontoEExtras-<versão>.apk`

---

## 6.0.7 — Rótulo de folgas mais claro

- A 2.ª quinzena passa a mostrar **“folgas não gozadas”** (não apenas “folgas”), para não parecer que são dias de descanso do período.
- A lista mensal passa a distinguir **“folgas gozadas”**; os totais mantêm o mesmo cálculo.

## 6.0.6 — Aviso de nova versão

- **Atualizações:** a app verifica as Releases do GitHub e mostra uma notificação com atalho para descarregar uma versão mais recente.
- A verificação acontece ao abrir a app (no máximo a cada 6 horas) e diariamente em segundo plano.

## 6.0.5 — Definições mais simples e tema automático

- **Definições:** os valores são guardados automaticamente; o botão **Guardar** foi removido.
- **Cópias locais:** os botões passam a chamar-se **Exportar cópia** e **Importar cópia**.
- **Google Drive:** **Tentar novamente** só aparece quando há erro ou envio pendente.
- **Tema Automático:** passa a seguir o modo claro/escuro do telemóvel no Android.

## 6.0.4 — Ponto e Extras

- **Novo nome:** Ponto e Extras (Android e repositórios).
- **Google Drive:** o backup passa a usar um nome neutro; o ficheiro antigo é encontrado automaticamente na pasta privada e migrado na próxima cópia.
- **Login Google:** nova página de autorização, sem referências ao nome antigo.

## 6.0.3 — Google Drive

- **Cópia automática no Google Drive:** Definições → Ligar Google Drive; login pelo browser e cópia na pasta privada da app no Drive do próprio utilizador. Restaura ao reinstalar/limpar dados depois de ligar o Drive. (O token expira ao fim de ~1h; a app mostra Reconectar se for preciso.)

## 6.0 — A grande atualização (2/12/2026)

As versões 5.0 a 5.9.12 foram todas lançadas a 2/12 e ficam resumidas aqui.
O que muda de facto:

- **Picagem automática por GPS:** sair do raio do trabalho pica a entrada;
  voltar pergunta se já terminaste a jornada (troca de carro não fecha o dia).
  O serviço funciona com a app fechada e o local muda-se nas Definições.
- **Notificações fiáveis:** alarmes do sistema com canal próprio, reposição
  depois de reiniciar o telemóvel, avisos de cada hora extra, do jantar e às
  12 horas de presença.
- **Widget no ecrã inicial:** contador decrescente até às 9 horas, hora de
  saída prevista e botão de picar — sem abrir a app.
- **Despesas numa só caixa** («a pagar pelo escritório») e **cobrança do dia**
  com dinheiro, multibanco, link ou misto, valor e **referência do serviço**.
- **Diária** passou a ser escolhida no detalhe do dia.
- **Interface reorganizada:** menu «⋯» no topo, botão do Excel ao lado,
  editor do dia em secções recolhíveis (nota sempre à vista), Definições por
  temas, animações ao abrir/fechar e botões Apagar/Guardar iguais.
- **Folgas:** o potencial vem sempre da **folha Excel do mês**; sem folha,
  contam-se **8 folgas base + feriados** (como a empresa faz).
- **Cópias automáticas** diárias para Downloads/Horas Extra/backups.
- **Correções:** turno a atravessar a meia-noite, tips fora das quinzenas,
  potencial das folgas sem contar duas vezes; instruções e novidades dentro da
  app atualizadas.

## 4.5 — Potencial de folgas correto

- O potencial de folgas do mês passou a ser lido das constantes da folha da
  empresa, em vez do total em cache (que vinha desatualizado e contava as
  folgas gozadas duas vezes).

## 4.4 — Turno a passar a meia-noite

- O «Picar saída» fica sempre a funcionar depois da meia-noite e a saída é
  registada no dia em que o turno começou.
- As tips deixaram de entrar no valor das quinzenas; ficam à parte.

## 3.9 — Preços congelados por dia

- Cada dia guarda o preço da hora extra e do jantar que estavam em vigor;
  mudar os valores nas Definições já não altera meses antigos.

## 3.6 — Diárias

- Diárias de circuito: 50 € em Portugal, 70 € no estrangeiro.

## 3.2 — Tips por dia

- Tips em euros e dólares, guardadas por dia e separadas do extra.

## 3.0 — Resumo

- Página de resumo com o total até à data e o valor de cada mês.

## 2.5 — Quinzenas

- Cartões das quinzenas e regra do dia normal de 9 horas.

## 2.3 — Avisos

- Notificação a cada hora extra e quando o extra chega ao valor do jantar.

## 2.0 — Base

- Tema escuro, importação de meses antigos e folha da empresa em Excel.
