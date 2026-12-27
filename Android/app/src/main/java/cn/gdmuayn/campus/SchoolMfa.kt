package cn.gdmuayn.campus

import android.content.Context
import android.view.ViewGroup.LayoutParams
import android.webkit.WebView

/**
 * Compose can measure a full-size AndroidView while the WebView itself still has WRAP_CONTENT
 * layout params. Chromium may then resolve CSS viewport height to zero even when innerHeight
 * is correct. Set both Android dimensions before attaching the view and before the first load.
 */
internal fun schoolWebView(context:Context):WebView=WebView(context).apply{
    layoutParams=LayoutParams(LayoutParams.MATCH_PARENT,LayoutParams.MATCH_PARENT)
}

/**
 * Geometry only, for the school's mobile challenge. The ordinary path is MATCH_PARENT.
 * On a broken renderer, resize only the collapsed viewport containers the school has
 * already displayed. Never reveal a hidden option, inspect a field, click, or reload.
 * Returns true only if the challenge is still missing its usable content.
 */
internal const val MFA_LAYOUT = """
(() => {
    if (window !== window.top || location.origin !== 'https://authserver.gdmu.edu.cn' ||
        !location.pathname.startsWith('/authserver/') || document.readyState !== 'complete' ||
        !document.body || innerHeight < 140 || innerWidth < 100) return false;
    const root=document.querySelector('body > .mobile-page-center-box');
    const content=root && root.querySelector('.mobile-page-content-box');
    const marker=!!document.querySelector('.mobile-reauth-tab-wrapper, [id="reAuthSubmitBtn"], script[src*="mobile-reAuth.js"]');
    const title=document.querySelector('header h1,header h2,header h3,header .title,header .common-header-title,header div');
    const known=title && /^(多因子验证|多因素验证|多因素认证|多因子认证|双因素认证|二次认证|Multifactor Authorization|Multi[- ]?factor Authentication)$/i.test(title.textContent.trim());
    if (!marker && !known) return false;
    const shown=e=>e && getComputedStyle(e).display!=='none' && getComputedStyle(e).visibility!=='hidden';
    const collapsed=e=>e.getBoundingClientRect().height<2;
    const viewport=Math.floor(innerHeight);
    const fit=(e,property,n)=>{
        const v=n+'px';
        if (e.style.getPropertyValue(property)!==v) e.style.setProperty(property,v,'important');
    };
    const modal=document.querySelectorAll('body > .trust-device-modal, body > .bind-guide-modal');
    for (const layer of modal) {
        if (!shown(layer)) continue;
        const wrap=layer.querySelector('.trust-device-wrapper,.bind-guide-wrapper');
        if (!shown(wrap)) continue;
        if (collapsed(layer) || collapsed(wrap) || layer.hasAttribute('data-campus-height')) {
            layer.setAttribute('data-campus-height','');
            fit(layer,'height',viewport);
            fit(wrap,'height',viewport);
        }
        return collapsed(layer)||collapsed(wrap);
    }
    if (!shown(root)||!shown(content)) return true;
    const room=Math.floor(innerHeight-Math.max(0,root.getBoundingClientRect().top));
    if (room<96) return false;
    if (collapsed(root)||getComputedStyle(content).maxHeight==='0px'||root.hasAttribute('data-campus-height')) {
        root.setAttribute('data-campus-height','');
        fit(root,'height',room);
        fit(content,'max-height',room);
    }
    if (collapsed(root)||collapsed(content)) return true;
    const sheet=content.querySelector('.mobile-page-white-box');
    return (!sheet || sheet.scrollHeight<40) && !content.querySelector('button,iframe,select,[role="button"],.mobile-reauth-tab-list');
})()
"""
