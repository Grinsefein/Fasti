package com.lateinlabs.chronoself.data.account

import android.accounts.AbstractAccountAuthenticator
import android.accounts.Account
import android.accounts.AccountAuthenticatorResponse
import android.accounts.AccountManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.IBinder
import com.lateinlabs.chronoself.MainActivity

class ChronoAuthenticatorService : Service() {

  private lateinit var authenticator: ChronoAccountAuthenticator

  override fun onCreate() {
    super.onCreate()
    authenticator = ChronoAccountAuthenticator(this)
  }

  override fun onBind(intent: Intent?): IBinder? = authenticator.iBinder

  private class ChronoAccountAuthenticator(private val context: Context) :
    AbstractAccountAuthenticator(context) {

    override fun editProperties(
      response: AccountAuthenticatorResponse?,
      accountType: String?,
    ): Bundle = Bundle()

    override fun addAccount(
      response: AccountAuthenticatorResponse?,
      accountType: String?,
      authTokenType: String?,
      requiredFeatures: Array<out String>?,
      options: Bundle?,
    ): Bundle {
      val intent =
        Intent(context, MainActivity::class.java).apply {
          putExtra(EXTRA_OPEN_ACCOUNT_DIALOG, true)
          putExtra(AccountManager.KEY_ACCOUNT_AUTHENTICATOR_RESPONSE, response)
        }
      return Bundle().apply {
        putParcelable(AccountManager.KEY_INTENT, intent)
      }
    }

    override fun confirmCredentials(
      response: AccountAuthenticatorResponse?,
      account: Account?,
      options: Bundle?,
    ): Bundle? = null

    override fun getAuthToken(
      response: AccountAuthenticatorResponse?,
      account: Account?,
      authTokenType: String?,
      options: Bundle?,
    ): Bundle =
      Bundle().apply {
        putInt(AccountManager.KEY_ERROR_CODE, AccountManager.ERROR_CODE_UNSUPPORTED_OPERATION)
        putString(AccountManager.KEY_ERROR_MESSAGE, "Manage account sign-in inside ChronoSelf.")
      }

    override fun getAuthTokenLabel(authTokenType: String?): String = "ChronoSelf Calendar"

    override fun updateCredentials(
      response: AccountAuthenticatorResponse?,
      account: Account?,
      authTokenType: String?,
      options: Bundle?,
    ): Bundle = Bundle()

    override fun hasFeatures(
      response: AccountAuthenticatorResponse?,
      account: Account?,
      features: Array<out String>?,
    ): Bundle =
      Bundle().apply {
        putBoolean(AccountManager.KEY_BOOLEAN_RESULT, false)
      }
  }

  companion object {
    const val EXTRA_OPEN_ACCOUNT_DIALOG = "com.lateinlabs.chronoself.EXTRA_OPEN_ACCOUNT_DIALOG"
  }
}
