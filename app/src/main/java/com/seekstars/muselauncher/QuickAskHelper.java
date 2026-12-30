package com.seekstars.muselauncher;

import org.json.JSONObject;

import java.util.List;

/**
 * 快捷提问草稿解析、目标校验与回原网页填入助手（纯 Java，零 Android 依赖）。
 *
 * 原则：
 * - 发送前必须看清目标账号、可改稿或取消，取消后绝不发送；
 * - 拒绝向休眠账号静默发送；
 * - 复杂交互可回原网页填入输入框，绝不自动点击发送。
 */
public final class QuickAskHelper {

    public static final int MAX_DRAFT_CHARS = 16_000;

    public static final class QuickAskDraft {
        public final String text;
        public final String subject;
        public final boolean hasSharedImage;
        public final String sharedImageLabel;
        public final boolean truncated;

        public QuickAskDraft(String text, String subject, boolean hasSharedImage,
                             String sharedImageLabel, boolean truncated) {
            this.text = text == null ? "" : text;
            this.subject = subject == null ? "" : subject;
            this.hasSharedImage = hasSharedImage;
            this.sharedImageLabel = sharedImageLabel == null ? "" : sharedImageLabel;
            this.truncated = truncated;
        }

        public boolean isEmpty() {
            return text.trim().isEmpty() && !hasSharedImage;
        }
    }

    public static final class ValidationResult {
        public final boolean ok;
        public final String errorCode;
        public final Account targetAccount;
        public final String cleanText;

        private ValidationResult(boolean ok, String errorCode, Account targetAccount, String cleanText) {
            this.ok = ok;
            this.errorCode = errorCode;
            this.targetAccount = targetAccount;
            this.cleanText = cleanText;
        }

        public static ValidationResult ok(Account account, String cleanText) {
            return new ValidationResult(true, "", account, cleanText);
        }

        public static ValidationResult fail(String errorCode) {
            return new ValidationResult(false, errorCode, null, "");
        }
    }

    private QuickAskHelper() {
    }

    public static QuickAskDraft fromSharedPayload(String subject, String text,
                                                  boolean hasImage, String imageLabel) {
        String cleanSub = subject == null ? "" : subject.replace("\r\n", "\n").trim();
        String cleanTxt = text == null ? "" : text.replace("\r\n", "\n").trim();
        String combined;
        if (!cleanSub.isEmpty() && !cleanTxt.isEmpty() && !cleanTxt.startsWith(cleanSub)) {
            combined = cleanSub + "\n\n" + cleanTxt;
        } else if (!cleanTxt.isEmpty()) {
            combined = cleanTxt;
        } else {
            combined = cleanSub;
        }
        boolean truncated = false;
        if (combined.length() > MAX_DRAFT_CHARS) {
            combined = combined.substring(0, MAX_DRAFT_CHARS);
            truncated = true;
        }
        String label = imageLabel == null ? "" : imageLabel.trim();
        return new QuickAskDraft(combined, cleanSub, hasImage, label, truncated);
    }

    public static ValidationResult validateSend(long accountId, List<Account> accounts, String draftText) {
        return validateDraft(accountId, accounts, draftText, false);
    }

    static ValidationResult validateDraft(long accountId, List<Account> accounts, String draftText,
                                          boolean hasImage) {
        String clean = draftText == null ? "" : draftText.replace("\r\n", "\n").trim();
        if (!hasImage && clean.isEmpty()) {
            return ValidationResult.fail("EMPTY_PROMPT");
        }
        if (clean.length() > MAX_DRAFT_CHARS) {
            clean = clean.substring(0, MAX_DRAFT_CHARS);
        }
        if (accountId <= 0L || accounts == null) {
            return ValidationResult.fail("NO_TARGET_ACCOUNT");
        }
        Account target = null;
        for (Account a : accounts) {
            if (a != null && a.id == accountId) {
                target = a;
                break;
            }
        }
        if (target == null) {
            return ValidationResult.fail("UNKNOWN_ACCOUNT");
        }
        if (target.hibernated) {
            return ValidationResult.fail("HIBERNATED_ACCOUNT");
        }
        if (hasImage && !target.logged) return ValidationResult.fail("SIGNED_OUT");
        return ValidationResult.ok(target, clean);
    }

    /**
     * 构造仅填入 Muse 网页输入框、绝不自动点击发送的 JS 脚本（用于复杂交互切回原网页）。
     */
    public static String buildFillComposerOnlyScript(String draftText) {
        return buildFillComposerOnlyScript(draftText, null);
    }

    /** expectedUrl is the URL captured by the host before scheduling the fill. */
    public static String buildFillComposerOnlyScript(String draftText, String expectedUrl) {
        return buildFillScript(draftText, expectedUrl, null);
    }

    static String buildFillScript(String draftText, String expectedUrl, String imageKey) {
        String draft = draftText == null ? "" : draftText.replace("\r\n", "\n").replace('\r', '\n');
        String page = expectedUrl == null ? "location.href" : JSONObject.quote(expectedUrl);
        return """
                (function(draft, page, imageKey) {
                  try {
                    if (location.href !== page) return 'page_changed';
                    if (!draft.trim() && !imageKey) return 'empty_draft';
                    if (location.protocol !== 'https:' || !/(^|\\.)muse\\.ai$/i.test(location.hostname)
                        || location.username || location.password || location.port
                        || !/^\\/(?:(?:thread|chat|space)\\/[a-z0-9_-]+\\/?)?$/i.test(location.pathname)) return 'no_composer';

                    const blocked = 'aside,nav,dialog,search,[role="dialog"],[role="search"],[role="searchbox"],'
                      + '[role="navigation"],[inert],[hidden],[aria-hidden="true"],[aria-disabled="true"],'
                      + '[aria-readonly="true"],[readonly],[disabled],[contenteditable="false"]';
                    function eligible(el) {
                      if (!el.isConnected || el.closest(blocked) || el.matches(':disabled') || el.readOnly) return false;
                      const form = el.closest('form');
                      if (form && form.querySelector('input[type="password"],input[autocomplete="one-time-code"]')) return false;
                      const hint = ['name','id','role','aria-label','placeholder','data-placeholder','data-testid','autocomplete']
                        .map(key => el.getAttribute(key)).join(' ');
                      if (/search|filter|password|username|e-?mail|one-time-code|feedback|rename|title|搜索|筛选|密码|验证码|邮箱|反馈|重命名|标题/i.test(hint)) return false;
                      const r = el.getBoundingClientRect();
                      if (r.width < 20 || r.height < 12 || r.bottom <= 0 || r.right <= 0
                          || r.top >= innerHeight || r.left >= innerWidth) return false;
                      for (let node = el; node; node = node.parentElement) {
                        const css = getComputedStyle(node);
                        if (css.display === 'none' || css.visibility === 'hidden' || css.visibility === 'collapse'
                            || css.opacity === '0' || css.contentVisibility === 'hidden' || css.pointerEvents === 'none') return false;
                      }
                      return true;
                    }
                    const selector = 'textarea,[contenteditable="true"],[contenteditable=""],[contenteditable="plaintext-only"]';
                    const candidates = Array.from(document.querySelectorAll(selector)).filter(eligible);
                    // Never guess between multiple editors, or switch to another if one is occupied.
                    if (candidates.length !== 1) return 'no_composer';
                    const el = candidates[0];
                    const textarea = el.tagName === 'TEXTAREA';
                    const read = () => textarea ? el.value : el.textContent;
                    const image = imageKey && document[imageKey];
                    if (imageKey && (!image || image.page !== page || Date.now() >= image.expires
                        || (image.editor && image.editor !== el))) return 'image_failed';
                    function check() {
                      if (location.href !== page) return 'page_changed';
                      if (!el.matches(selector) || !eligible(el)) return 'no_composer';
                      if (!textarea && el.querySelector('img,video,audio,iframe,svg,canvas,[contenteditable="false"]')) return 'occupied';
                      const current = read();
                      if (current === draft && !image) return 'ok';
                      if (current) return 'occupied';
                      if (textarea && el.maxLength >= 0 && draft.length > el.maxLength) return 'too_long';
                      return null;
                    }
                    let status = check();
                    if (status) return status;
                    if (!image || !image.editor) el.focus();
                    // A focus handler can restore a saved draft, replace the editor or navigate.
                    status = check();
                    if (status) return status;
                    if (image) {
                      const scope = el.closest('form') || el.parentElement.closest('[data-testid*="composer" i],main,[role="main"]')
                        || el.parentElement;
                      const preview = 'button[aria-label*="Remove" i],button[aria-label*="移除"],button[aria-label*="删除附件"],'
                        + '[data-testid*="attachment-preview" i],img[src^="blob:"]';
                      const visible = node => !node.closest('[hidden],[aria-hidden="true"]')
                        && node.getClientRects().length && getComputedStyle(node).visibility === 'visible'
                        && getComputedStyle(node).opacity !== '0';
                      const hasPreview = () => Array.from(scope.querySelectorAll(preview)).some(visible)
                        || scope.innerText.split(/\\r?\\n/).some(line => line.trim() === image.name);
                      const errors = '[role="alert"],[data-testid*="upload-error" i],[data-state="error"]';
                      if (Array.from(scope.querySelectorAll(errors)).some(visible)) return 'image_failed';
                      if (image.editor) {
                        // A hidden FileList alone is not evidence that the chat accepted the attachment.
                        if (scope !== image.scope || Date.now() >= image.expires) return 'image_failed';
                        const files = image.input.files;
                        if (files.length && (files.length !== 1 || files[0] !== image.file)) return 'image_failed';
                        if (!hasPreview()) return 'image_pending';
                        delete document[imageKey];
                      } else {
                        const inputs = Array.from(scope.querySelectorAll('input[type="file"]')).filter(input => {
                          if (input.matches(':disabled') || input.closest('aside,nav,dialog,[role="dialog"],[inert]')
                              || input.form !== el.closest('form') || input.hasAttribute('capture')) return false;
                          const name = [input.id,input.name,input.getAttribute('aria-label'),input.dataset.testid].join(' ');
                          if (/avatar|profile|logo|cover|头像|封面/i.test(name)) return false;
                          const accept = input.accept.toLowerCase().split(',').map(x => x.trim());
                          return !input.accept.trim() || accept.some(x => x === '*/*' || x === 'image/*' || x === image.mime ||
                            (x.startsWith('.') && image.name.toLowerCase().endsWith(x)));
                        });
                        if (inputs.length !== 1) return 'no_image_input';
                        const input = inputs[0];
                        if (input.files.length || hasPreview()) return 'occupied';
                        const file = new File(image.parts, image.name, {type:image.mime});
                        if (!file.size || file.size !== image.bytes || Date.now() >= image.expires) return 'image_failed';
                        const transfer = new DataTransfer();
                        transfer.items.add(file);
                        input.files = transfer.files;
                        if (input.files.length !== 1 || input.files[0].size !== file.size) return 'image_failed';
                        Object.assign(image, {editor:el, scope, input, file, parts:null});
                        input.dispatchEvent(new Event("input", {bubbles:true}));
                        if (!input.isConnected || location.href !== page || !eligible(el) || read()) return 'image_failed';
                        input.dispatchEvent(new Event('change', {bubbles:true}));
                        if (location.href !== page || !el.isConnected || !eligible(el) || read()) return 'image_failed';
                        return 'image_pending';
                      }
                    }
                    if (draft) {
                      if (textarea) {
                        Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, 'value').set.call(el, draft);
                      } else {
                        el.textContent = draft;
                      }
                      el.dispatchEvent(new Event('input', {bubbles:true}));
                    }
                    if (location.href !== page) return 'page_changed';
                    return el.isConnected && read() === draft ? 'ok' : 'fill_failed';
                  } catch (e) {
                    return 'fill_failed';
                  }
                })""" + "(" + JSONObject.quote(draft) + "," + page
                + (imageKey == null ? "" : "," + JSONObject.quote(imageKey)) + ");";
    }

    /** Keep each WebView IPC small. Staging touches no controls and is scoped to the current document. */
    static String buildImageChunkScript(String page, String key, int index, String base64, String name,
                                        String mime, int bytes, long expires) {
        return """
                ((page, key, index, chunk, name, mime, bytes, expires) => {
                  if (location.href !== page || Date.now() >= expires || window !== window.top
                      || (index === 0 && document[key])) return false;
                  if (index === 0) Object.defineProperty(document, key,
                    {configurable:true, value:{page, name, mime, bytes, expires, parts:[]}});
                  const data = document[key];
                  if (!data || !data.parts || data.parts.length !== index || data.page !== page
                      || data.name !== name || data.mime !== mime || data.bytes !== bytes || data.expires !== expires) return false;
                  const binary = atob(chunk);
                  const part = new Uint8Array(binary.length);
                  for (let i = 0; i < part.length; ++i) part[i] = binary.charCodeAt(i);
                  data.parts.push(part);
                  return true;
                })""" + "(" + JSONObject.quote(page) + "," + JSONObject.quote(key) + "," + index + ","
                + JSONObject.quote(base64) + "," + JSONObject.quote(name) + "," + JSONObject.quote(mime)
                + "," + bytes + "," + expires + ");";
    }
}
