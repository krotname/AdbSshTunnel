"""Shared locale selection for the desktop UI and its problem messages."""
from functools import lru_cache
import json
import locale
from pathlib import Path

LANGUAGES = ('system', 'en', 'ru', 'zh-Hans', 'es', 'de')
LANGUAGE_NAMES = {'system': 'System', 'en': 'English', 'ru': 'Русский',
                  'zh-Hans': '简体中文', 'es': 'Español', 'de': 'Deutsch'}


@lru_cache(maxsize=3)
def catalog(language):
    return json.loads((Path(__file__).with_name('locales') / (language + '.json')).read_text('utf-8'))


def translate(en, ru, language='system', system_locale=None):
    if language == 'system':
        language = (system_locale if system_locale is not None else locale.getlocale()[0]) or 'en'
        language = language.replace('_', '-').split('-')[0]
        if language == 'zh':
            language = 'zh-Hans'
    if language == 'ru':
        return ru
    if language not in ('zh-Hans', 'es', 'de'):
        return en
    translated = catalog(language).get(en, en)
    # Prefixes are concatenated with runtime values; retain their spacing.
    suffix = en[len(en.rstrip()):]
    return translated.rstrip() + suffix
