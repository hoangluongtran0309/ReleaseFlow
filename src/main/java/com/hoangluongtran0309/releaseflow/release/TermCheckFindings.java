package com.hoangluongtran0309.releaseflow.release;

import java.util.List;

/** What a term check found, as its row keeps it: each cited text once, and the terms that cite them. */
record TermCheckFindings(List<TermCheckText> texts, List<TermCheckTerm> terms) {
}
