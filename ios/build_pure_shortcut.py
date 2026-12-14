#!/usr/bin/env python3
"""Build 'Mojahid Downloader Pure.shortcut' — pure iOS Shortcut, no Scriptable.
Flow: share-sheet URL (or Ask) -> quality menu -> cobalt POST -> parse url/picker
-> download file -> Save to Photo Album (video) / Save File (MP3) -> notification.
Unsigned binary plist; Apple may refuse import (manual guide is the fallback).
"""
import plistlib, uuid, os

def U(): return str(uuid.uuid4()).upper()
OBJ = "\ufffc"

def tok_var(name):  # WFTextTokenString holding one variable
    return {"Value": {"attachmentsByRange": {"{0, 1}": {"Type": "Variable", "VariableName": name}},
                      "string": OBJ},
            "WFSerializationType": "WFTextTokenString"}

def tok_lit(s):
    return {"Value": {"string": s}, "WFSerializationType": "WFTextTokenString"}

def att_var(name):  # WFTextTokenAttachment referencing a variable
    return {"Value": {"Type": "Variable", "VariableName": name},
            "WFSerializationType": "WFTextTokenAttachment"}

def att_out(uid, name):
    return {"Value": {"OutputName": name, "OutputUUID": uid, "Type": "ActionOutput"},
            "WFSerializationType": "WFTextTokenAttachment"}

def att_input():
    return {"Value": {"Type": "ExtensionInput"}, "WFSerializationType": "WFTextTokenAttachment"}

def act(ident, **params):
    return {"WFWorkflowActionIdentifier": ident, "WFWorkflowActionParameters": params}

def dict_field(pairs):
    """pairs: list of (key, token_dict) -> WFDictionaryFieldValue"""
    items = []
    for k, v in pairs:
        items.append({"UUID": U(), "WFItemType": 0,
                      "WFKey": tok_lit(k), "WFValue": v})
    return {"Value": {"WFDictionaryFieldValueItems": items},
            "WFSerializationType": "WFDictionaryFieldValue"}

A = []
# 1. Comment
A.append(act("is.workflow.actions.comment",
             WFCommentActionText="Mojahid Downloader (Pure Shortcut, Scriptable lagbe na). "
                                 "Share -> Mojahid Downloader -> quality -> download. Developer: Mujahid"))
# 2. Get URLs from Input -> Link
u_urls = U()
A.append(act("is.workflow.actions.detect.link", UUID=u_urls, WFInput=att_input(),
             CustomOutputName="URLs"))
A.append(act("is.workflow.actions.setvariable", WFVariableName="Link",
             WFInput=att_out(u_urls, "URLs")))
# 3. If Link does not have any value -> Ask for Input -> Link
g_ask = U()
A.append(act("is.workflow.actions.conditional", GroupingIdentifier=g_ask, WFControlFlowMode=0,
             WFCondition=101, WFInput=att_var("Link")))
u_ask = U()
A.append(act("is.workflow.actions.ask", UUID=u_ask,
             WFAskActionPrompt="Video-r link ekhane bosan (paste korun):",
             WFInputType="URL", CustomOutputName="Provided Input"))
A.append(act("is.workflow.actions.setvariable", WFVariableName="Link",
             WFInput=att_out(u_ask, "Provided Input")))
A.append(act("is.workflow.actions.conditional", GroupingIdentifier=g_ask, WFControlFlowMode=2))

# 4. Quality menu; each case sets Quality + Mode
menu_items = ["720p (সেরা, নির্ভরযোগ্য)", "480p", "360p (ছোট file)", "1080p (চেষ্টা)", "MP3 audio (গান)"]
menu_vals = [("720", "video"), ("480", "video"), ("360", "video"), ("1080", "video"), ("mp3", "audio")]
g_menu = U()
A.append(act("is.workflow.actions.choosefrommenu", GroupingIdentifier=g_menu, WFControlFlowMode=0,
             WFMenuPrompt="কোন quality download করবেন?", WFMenuItems=menu_items))
for title, (q, mode) in zip(menu_items, menu_vals):
    A.append(act("is.workflow.actions.choosefrommenu", GroupingIdentifier=g_menu,
                 WFControlFlowMode=1, WFMenuItemTitle=title))
    for varname, val in (("Quality", q), ("Mode", mode)):
        u_t = U()
        A.append(act("is.workflow.actions.gettext", UUID=u_t, WFText=tok_lit(val),
                     CustomOutputName="Text"))
        A.append(act("is.workflow.actions.setvariable", WFVariableName=varname,
                     WFInput=att_out(u_t, "Text")))
A.append(act("is.workflow.actions.choosefrommenu", GroupingIdentifier=g_menu, WFControlFlowMode=2,
             UUID=U()))

# 5. If Mode is audio -> cobalt audio POST, Otherwise -> cobalt video POST; both -> Response
def cobalt_post(body_pairs):
    return act("is.workflow.actions.downloadurl", UUID=U(),
               WFURL="https://api.cobalt.liubquanti.click/",
               WFHTTPMethod="POST", WFHTTPBodyType="JSON",
               WFHTTPHeaders=dict_field([("Accept", tok_lit("application/json")),
                                         ("Content-Type", tok_lit("application/json"))]),
               WFJSONValues=dict_field(body_pairs),
               CustomOutputName="Contents of URL")

g_mode = U()
A.append(act("is.workflow.actions.conditional", GroupingIdentifier=g_mode, WFControlFlowMode=0,
             WFCondition=4, WFConditionalActionString="audio", WFInput=att_var("Mode")))
p = cobalt_post([("url", tok_var("Link")), ("downloadMode", tok_lit("audio")),
                 ("audioFormat", tok_lit("mp3"))])
A.append(p)
A.append(act("is.workflow.actions.setvariable", WFVariableName="Response",
             WFInput=att_out(p["WFWorkflowActionParameters"]["UUID"], "Contents of URL")))
A.append(act("is.workflow.actions.conditional", GroupingIdentifier=g_mode, WFControlFlowMode=1))
p = cobalt_post([("url", tok_var("Link")), ("videoQuality", tok_var("Quality"))])
A.append(p)
A.append(act("is.workflow.actions.setvariable", WFVariableName="Response",
             WFInput=att_out(p["WFWorkflowActionParameters"]["UUID"], "Contents of URL")))
A.append(act("is.workflow.actions.conditional", GroupingIdentifier=g_mode, WFControlFlowMode=2))

# 6. Status = Response[status]
u_status = U()
A.append(act("is.workflow.actions.getvalueforkey", UUID=u_status,
             WFGetDictionaryValueType="Value", WFDictionaryKey="status",
             WFInput=att_var("Response"), CustomOutputName="Dictionary Value"))
A.append(act("is.workflow.actions.setvariable", WFVariableName="Status",
             WFInput=att_out(u_status, "Dictionary Value")))

# 7. If Status is picker -> first picker item url, Otherwise -> Response[url]; both -> FileURL
g_pick = U()
A.append(act("is.workflow.actions.conditional", GroupingIdentifier=g_pick, WFControlFlowMode=0,
             WFCondition=4, WFConditionalActionString="picker", WFInput=att_var("Status")))
u_picker = U()
A.append(act("is.workflow.actions.getvalueforkey", UUID=u_picker,
             WFGetDictionaryValueType="Value", WFDictionaryKey="picker",
             WFInput=att_var("Response"), CustomOutputName="Dictionary Value"))
u_first = U()
A.append(act("is.workflow.actions.getitemfromlist", UUID=u_first,
             WFItemSpecifier="First Item",
             WFInput=att_out(u_picker, "Dictionary Value"), CustomOutputName="Item from List"))
u_purl = U()
A.append(act("is.workflow.actions.getvalueforkey", UUID=u_purl,
             WFGetDictionaryValueType="Value", WFDictionaryKey="url",
             WFInput=att_out(u_first, "Item from List"), CustomOutputName="Dictionary Value"))
A.append(act("is.workflow.actions.setvariable", WFVariableName="FileURL",
             WFInput=att_out(u_purl, "Dictionary Value")))
A.append(act("is.workflow.actions.conditional", GroupingIdentifier=g_pick, WFControlFlowMode=1))
u_url = U()
A.append(act("is.workflow.actions.getvalueforkey", UUID=u_url,
             WFGetDictionaryValueType="Value", WFDictionaryKey="url",
             WFInput=att_var("Response"), CustomOutputName="Dictionary Value"))
A.append(act("is.workflow.actions.setvariable", WFVariableName="FileURL",
             WFInput=att_out(u_url, "Dictionary Value")))
A.append(act("is.workflow.actions.conditional", GroupingIdentifier=g_pick, WFControlFlowMode=2))

# 8. If FileURL empty -> alert + stop
g_err = U()
A.append(act("is.workflow.actions.conditional", GroupingIdentifier=g_err, WFControlFlowMode=0,
             WFCondition=101, WFInput=att_var("FileURL")))
A.append(act("is.workflow.actions.alert",
             WFAlertActionTitle="Mojahid Downloader",
             WFAlertActionMessage="Download holo na 😔 Server busy thakte pare, ba ei quality-te hobe na. "
                                  "Abar chesta korun, 720p diye try korun. Private video download hobe na.",
             WFAlertActionCancelButtonShown=False))
A.append(act("is.workflow.actions.exit"))
A.append(act("is.workflow.actions.conditional", GroupingIdentifier=g_err, WFControlFlowMode=2))

# 9. Download the media file -> MediaFile
u_dl = U()
A.append(act("is.workflow.actions.downloadurl", UUID=u_dl, WFURL=tok_var("FileURL"),
             WFHTTPMethod="GET", CustomOutputName="Contents of URL"))
A.append(act("is.workflow.actions.setvariable", WFVariableName="MediaFile",
             WFInput=att_out(u_dl, "Contents of URL")))

# 10. If audio -> Save File, Otherwise -> Save to Photo Album
g_save = U()
A.append(act("is.workflow.actions.conditional", GroupingIdentifier=g_save, WFControlFlowMode=0,
             WFCondition=4, WFConditionalActionString="audio", WFInput=att_var("Mode")))
A.append(act("is.workflow.actions.documentpicker.save", WFInput=att_var("MediaFile"),
             WFAskWhereToSave=True))
A.append(act("is.workflow.actions.conditional", GroupingIdentifier=g_save, WFControlFlowMode=1))
A.append(act("is.workflow.actions.savetocameraroll", WFInput=att_var("MediaFile")))
A.append(act("is.workflow.actions.conditional", GroupingIdentifier=g_save, WFControlFlowMode=2))

# 11. Notification
A.append(act("is.workflow.actions.notification",
             WFNotificationActionTitle="Mojahid Downloader",
             WFNotificationActionBody="Download শেষ ✅ Video হলে Photos-এ আছে, MP3 হলে Files-এ আছে।",
             WFNotificationActionSound=True))

workflow = {
    "WFWorkflowActions": A,
    "WFWorkflowClientVersion": "2607.1",
    "WFWorkflowHasOutputFallback": False,
    "WFWorkflowHasShortcutInputVariables": True,
    "WFWorkflowIcon": {"WFWorkflowIconGlyphNumber": 59511, "WFWorkflowIconStartColor": 4282601983},
    "WFWorkflowImportQuestions": [],
    "WFWorkflowInputContentItemClasses": ["WFURLContentItem", "WFStringContentItem"],
    "WFWorkflowMinimumClientVersion": 900,
    "WFWorkflowMinimumClientVersionString": "900",
    "WFWorkflowName": "Mojahid Downloader",
    "WFWorkflowTypes": ["ActionExtension", "WatchKit"],
}

outs = [
    os.path.expanduser("~/workspace/goals/mojahid-downloader/files/Mojahid Downloader Pure.shortcut"),
    os.path.expanduser("~/workspace/mojahid-downloader-ios/Mojahid Downloader Pure.shortcut"),
    os.path.expanduser("~/workspace/mojahid-downloader-repo/ios/Mojahid Downloader Pure.shortcut"),
]
for out in outs:
    os.makedirs(os.path.dirname(out), exist_ok=True)
    with open(out, "wb") as f:
        plistlib.dump(workflow, f, fmt=plistlib.FMT_BINARY)
    print(out, os.path.getsize(out), "bytes,", len(A), "actions")

# verify parse + control-flow balance + menu match
d = plistlib.load(open(outs[0], "rb"))
acts = d["WFWorkflowActions"]
from collections import Counter
groups = {}
for a in acts:
    p = a["WFWorkflowActionParameters"]
    if "GroupingIdentifier" in p:
        groups.setdefault(p["GroupingIdentifier"], []).append(p["WFControlFlowMode"])
for g, modes in groups.items():
    assert modes[0] == 0 and modes[-1] == 2, (g, modes)
menu = [a for a in acts if a["WFWorkflowActionIdentifier"].endswith("choosefrommenu")]
items = menu[0]["WFWorkflowActionParameters"]["WFMenuItems"]
cases = [a["WFWorkflowActionParameters"]["WFMenuItemTitle"] for a in menu
         if a["WFWorkflowActionParameters"]["WFControlFlowMode"] == 1]
assert items == cases, (items, cases)
print("OK: parse, control-flow balance,", len(groups), "blocks, menu items match cases")
print(Counter(a["WFWorkflowActionIdentifier"] for a in acts))
