<#--
  Nexlify login layout: the "split" variant of the SPA's AuthLayout (frontend/src/patterns/AuthLayout.tsx, DESIGN.md
  "Auth layout"). A 640px gentian (RAL 5010) brand panel with the workspace fan deck on the left, the form on white
  (max 400px) on the right; below 1024px the panel drops and a compact brand lockup leads the form.
  Copied from keycloak.v2 26.0.0 template.ftl: the macros, nested sections and PF5 form classes are kept so every
  page of the parent theme (login, register, reset, OTP, info/error, ...) renders inside this frame unchanged.
-->
<#import "field.ftl" as field>
<#macro username>
  <#assign label>
    <#if !realm.loginWithEmailAllowed>${msg("username")}<#elseif !realm.registrationEmailAsUsername>${msg("usernameOrEmail")}<#else>${msg("email")}</#if>
  </#assign>
  <@field.group name="username" label=label>
    <div class="${properties.kcInputGroup}">
      <div class="${properties.kcInputGroupItemClass} ${properties.kcFill}">
        <span class="${properties.kcInputClass} ${properties.kcFormReadOnlyClass}">
          <input id="kc-attempted-username" value="${auth.attemptedUsername}" readonly>
        </span>
      </div>
      <div class="${properties.kcInputGroupItemClass}">
        <button id="reset-login" class="${properties.kcFormPasswordVisibilityButtonClass} kc-login-tooltip" type="button"
              aria-label="${msg('restartLoginTooltip')}" onclick="location.href='${url.loginRestartFlowUrl}'">
            <i class="fa-sync-alt fas" aria-hidden="true"></i>
            <span class="kc-tooltip-text">${msg("restartLoginTooltip")}</span>
        </button>
      </div>
    </div>
  </@field.group>
</#macro>

<#-- Fan-deck mark: three enamel strips, RAL 1003 · 5015 · 6024 (frontend NexlifyIcon). -->
<#macro mark size=22>
  <svg class="nx-mark" viewBox="0 0 19 24" width="${(size * 19 / 24)?round}" height="${size}" fill="none" aria-hidden="true">
    <rect x="0" y="0" width="5" height="24" rx="1" fill="#f7b500"/>
    <rect x="7" y="0" width="5" height="24" rx="1" fill="#2874b2"/>
    <rect x="14" y="0" width="5" height="24" rx="1" fill="#00845a"/>
  </svg>
</#macro>

<#macro lockup tone="light">
  <span class="nx-lockup nx-lockup--${tone}">
    <@mark />
    <span class="nx-lockup__word">Nexlify</span>
    <span class="nx-lockup__tag">SCM</span>
  </span>
</#macro>

<#macro registrationLayout bodyClass="" displayInfo=false displayMessage=true displayRequiredFields=false>
<!DOCTYPE html>
<html class="${properties.kcHtmlClass!}"<#if realm.internationalizationEnabled> lang="${locale.currentLanguageTag}"</#if>>

<head>
    <meta charset="utf-8">
    <meta http-equiv="Content-Type" content="text/html; charset=UTF-8" />
    <meta name="robots" content="noindex, nofollow">
    <meta name="color-scheme" content="light dark">

    <#if properties.meta?has_content>
        <#list properties.meta?split(' ') as meta>
            <meta name="${meta?split('==')[0]}" content="${meta?split('==')[1]}"/>
        </#list>
    </#if>
    <title>${msg("loginTitle",(realm.displayName!''))}</title>
    <link rel="icon" type="image/svg+xml" href="${url.resourcesPath}/img/logo.svg" />
    <#-- Barlow (UI) + Barlow Semi Condensed (labels) + JetBrains Mono (codes): the SPA's fonts (frontend/index.html). -->
    <link rel="preconnect" href="https://fonts.googleapis.com" />
    <link rel="preconnect" href="https://fonts.gstatic.com" crossorigin />
    <link href="https://fonts.googleapis.com/css2?family=Barlow:wght@400;500;600;700&family=Barlow+Semi+Condensed:wght@500;600&family=JetBrains+Mono:wght@400;500&display=swap" rel="stylesheet" />
    <#if properties.stylesCommon?has_content>
        <#list properties.stylesCommon?split(' ') as style>
            <link href="${url.resourcesCommonPath}/${style}" rel="stylesheet" />
        </#list>
    </#if>
    <#if properties.styles?has_content>
        <#list properties.styles?split(' ') as style>
            <link href="${url.resourcesPath}/${style}" rel="stylesheet" />
        </#list>
    </#if>
    <script type="importmap">
        {
            "imports": {
                "rfc4648": "${url.resourcesCommonPath}/vendor/rfc4648/rfc4648.js"
            }
        }
    </script>
    <#if properties.scripts?has_content>
        <#list properties.scripts?split(' ') as script>
            <script src="${url.resourcesPath}/${script}" type="text/javascript"></script>
        </#list>
    </#if>
    <#if scripts??>
        <#list scripts as script>
            <script src="${script}" type="text/javascript"></script>
        </#list>
    </#if>
    <script type="module" src="${url.resourcesPath}/js/passwordVisibility.js"></script>
    <script type="module">
        import { checkCookiesAndSetTimer } from "${url.resourcesPath}/js/authChecker.js";

        checkCookiesAndSetTimer(
            "${url.ssoLoginInOtherTabsUrl?no_esc}"
        );

        // Night shift follows the OS setting (the SPA's own toggle lives on another origin).
        const DARK_MODE_CLASS = "pf-v5-theme-dark";
        const mediaQuery = window.matchMedia("(prefers-color-scheme: dark)");
        updateDarkMode(mediaQuery.matches);
        mediaQuery.addEventListener("change", (event) => updateDarkMode(event.matches));
        function updateDarkMode(isEnabled) {
          document.documentElement.classList.toggle(DARK_MODE_CLASS, isEnabled);
        }
    </script>
</head>

<body id="keycloak-bg" class="nx-body ${properties.kcBodyClass!} ${bodyClass}">

<div class="nx-auth">
  <#-- Brand panel (≥ 1024px): lockup · hero · workspace fan deck · RAL footer. Decorative except the hero copy. -->
  <aside class="nx-brand">
    <@lockup tone="rail" />
    <div class="nx-brand__middle">
      <div class="nx-hero">
        <p class="nx-hero__title">${msg("nxHeroTitle")}</p>
        <p class="nx-hero__text">${msg("nxHeroText")}</p>
      </div>
      <div class="nx-deck" aria-hidden="true">
        <#assign deck = [
          {"key": "nxWsBuyer", "ral": "5015", "tone": "buyer"},
          {"key": "nxWsSupplier", "ral": "4005", "tone": "seller"},
          {"key": "nxWsWarehouse", "ral": "1003", "tone": "warehouse"},
          {"key": "nxWsLogistics", "ral": "6024", "tone": "logistics"},
          {"key": "nxWsDriver", "ral": "2009", "tone": "driver"},
          {"key": "nxWsPlatform", "ral": "3020", "tone": "platform"},
          {"key": "nxWsCompany", "ral": "7016", "tone": "company"}
        ]>
        <#list deck as ws>
          <div class="nx-deck__swatch nx-ws-${ws.tone}" style="--nx-angle: ${-(deck?size - 1 - ws?index) * 6}deg">
            <span class="nx-deck__rivet"></span>
            <span class="nx-deck__name">${msg(ws.key)}</span>
            <span class="nx-deck__ral">RAL ${ws.ral}</span>
          </div>
        </#list>
      </div>
    </div>
    <span class="nx-brand__footer"><span class="nx-brand__chip"></span>RAL 5010 · Enzianblau</span>
  </aside>

  <main class="nx-panel">
    <#if realm.internationalizationEnabled && locale.supported?size gt 1>
      <div class="nx-locale">
        <label class="nx-visually-hidden" for="login-select-toggle">${msg("languages")}</label>
        <select id="login-select-toggle" onchange="if (this.value) window.location.href=this.value">
          <#list locale.supported?sort_by("label") as l>
            <option value="${l.url}" ${(l.languageTag == locale.currentLanguageTag)?then('selected','')}>${l.label}</option>
          </#list>
        </select>
      </div>
    </#if>

    <div class="nx-column">
      <span class="nx-column__lockup"><@lockup /></span>

      <header class="nx-column__header">
        <h1 class="nx-title" id="kc-page-title"><#nested "header"></h1>
      </header>

      <div class="nx-column__body">
        <#if !(auth?has_content && auth.showUsername() && !auth.showResetCredentials())>
            <#if displayRequiredFields>
                <p class="nx-required"><span class="${properties.kcInputRequiredClass!}">*</span> ${msg("requiredFields")}</p>
            </#if>
        <#else>
            <#if displayRequiredFields>
                <p class="nx-required"><span class="${properties.kcInputRequiredClass!}">*</span> ${msg("requiredFields")}</p>
            </#if>
            <div class="${properties.kcFormClass} nx-attempted">
              <#nested "show-username">
              <@username />
            </div>
        </#if>

        <#-- App-initiated actions should not see warning messages about the need to complete the action during login. -->
        <#if displayMessage && message?has_content && (message.type != 'warning' || !isAppInitiatedAction??)>
            <div class="nx-alert nx-alert--${(message.type = 'error')?then('danger', message.type)}" role="${(message.type = 'error')?then('alert', 'status')}">
                <span class="nx-alert__icon" aria-hidden="true">
                  <#if message.type = 'success'><i class="fas fa-check-circle"></i></#if>
                  <#if message.type = 'warning'><i class="fas fa-exclamation-triangle"></i></#if>
                  <#if message.type = 'error'><i class="fas fa-exclamation-circle"></i></#if>
                  <#if message.type = 'info'><i class="fas fa-info-circle"></i></#if>
                </span>
                <span class="nx-alert__text kc-feedback-text">${kcSanitize(message.summary)?no_esc}</span>
            </div>
        </#if>

        <#nested "form">

        <#if auth?has_content && auth.showTryAnotherWayLink()>
          <form id="kc-select-try-another-way-form" action="${url.loginAction}" method="post" novalidate="novalidate">
              <input type="hidden" name="tryAnotherWay" value="on"/>
              <a id="try-another-way" href="javascript:document.forms['kc-select-try-another-way-form'].submit()"
                  class="${properties.kcButtonSecondaryClass} ${properties.kcButtonBlockClass}">
                    ${kcSanitize(msg("doTryAnotherWay"))?no_esc}
              </a>
          </form>
        </#if>

        <#assign social><#nested "socialProviders"></#assign>
        <#if social?markup_string?trim?has_content>
          <div class="nx-social">${social}</div>
        </#if>

        <#if displayInfo>
          <div id="kc-info" class="nx-info">
              <div id="kc-info-wrapper">
                  <#nested "info">
              </div>
          </div>
        </#if>
      </div>
    </div>
  </main>
</div>
</body>
</html>
</#macro>
