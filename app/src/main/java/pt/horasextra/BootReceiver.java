package pt.horasextra;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Repõe os avisos e a picagem automática depois de o telemóvel reiniciar.
 * Sem isto, os alarmes do sistema desapareciam no reinício (e as horas extra
 * deixavam de avisar nesse dia).
 */
public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        String acao = intent == null ? "" : intent.getAction();
        if (acao == null) { return; }
        if (!Intent.ACTION_BOOT_COMPLETED.equals(acao)
                && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(acao)
                && !"android.intent.action.QUICKBOOT_POWERON".equals(acao)) {
            return;
        }
        try {
            ExtraAlarms.ensureChannels(context);
            ExtraAlarms.restore(context);
            UpdateChecker.ensureScheduled(context);
        } catch (Exception ignored) {
            // nunca rebentar no arranque
        }
        try {
            if (WorkLocationService.isEnabled(context)) {
                WorkLocationService.start(context);
            }
        } catch (Exception ignored) {
            // sem serviço é melhor do que um crash no arranque
        }
    }
}
