"""ask.py KIND: has the mock model ask for tools, and prints the message that Claude must get for it."""
import json, os, sys, time

HOME = os.path.expanduser("~")
PROJECT = HOME + "/proj"
NOTEBOOK = PROJECT + "/n.ipynb"


def question(multi):
    options = [{"label": "Three", "description": "a"}, {"label": "One", "description": "b"}]
    return ["AskUserQuestion", {"questions": [{"question": "How should this be done?", "header": "Split", "multiSelect": multi, "options": options}]}]


KINDS = {
    "bash": [["Bash", {"command": "touch /home/tester/marker", "description": "Create a marker"}]],
    "edit": [["Read", {"file_path": PROJECT + "/a.py"}], ["Edit", {"file_path": PROJECT + "/a.py", "old_string": "old", "new_string": "new"}]],
    "fetch": [["WebFetch", {"url": "https://example.com/docs", "prompt": "What does it say?"}]],
    "notebook": [["Read", {"file_path": NOTEBOOK}], ["NotebookEdit", {"notebook_path": NOTEBOOK, "cell_id": "c1", "new_source": "x = 2"}]],
    "single": [question(False)],
    "multi": [question(True)],
}
if os.path.exists(HOME + "/marker"):
    os.remove(HOME + "/marker")
with open(PROJECT + "/a.py", "w") as f:
    f.write("x = 'old'\n")
with open(NOTEBOOK, "w") as f:
    cell = {"cell_type": "code", "id": "c1", "metadata": {}, "source": ["x = 1"], "outputs": [], "execution_count": None}
    json.dump({"cells": [cell], "metadata": {"language_info": {"name": "python"}}, "nbformat": 4, "nbformat_minor": 5}, f)
run = "r%d" % (time.time() * 10)
with open("/tmp/tools.json", "w") as f:
    json.dump({"run": run, "seq": KINDS[sys.argv[1]]}, f)
print("GOTOOL " + run)
