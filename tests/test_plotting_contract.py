"""Synthetic plotting contracts; these fixtures are never formal experiment data."""
from pathlib import Path
import copy
import csv
import importlib.util
import json
import shutil
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]


def load_module(name, path):
    spec = importlib.util.spec_from_file_location(name, path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


plot = load_module('publication_plot_contract', ROOT / 'plotting/make_gpops_paper_figures.py')


class PlotDataContractTests(unittest.TestCase):
    def test_prepooled_seed_ci_n_and_run_ids_are_preserved(self):
        run_ids = json.dumps([f'case-{index}' for index in range(10)])
        row = {'parameterValue': '.2', 'methodKey': 'gpops', 'scale': 'pooled', 'n': '5', 'rowCount': '5',
               'rawRowCount': '10', 'blockUnit': 'independent_seed', 'runIds': run_ids,
               'mean_totalRentalCost': '120', 'ci95_totalRentalCost': '17',
               'mean_positiveTimeViolationRatio': '.02', 'ci95_positiveTimeViolationRatio': '.003'}
        result, = plot.weighted_pool([row], ['parameterValue', 'methodKey'],
                                     ['mean_totalRentalCost', 'mean_positiveTimeViolationRatio'])
        self.assertEqual('17', result.get('ci95_totalRentalCost'), 'Precomputed seed-block CI was discarded')
        self.assertEqual('5', result.get('n'))
        self.assertEqual('10', result.get('rawRowCount'))
        self.assertEqual(run_ids, result.get('runIds'))

    def test_scale_rows_cannot_be_repooled_without_seed_blocks(self):
        rows = [{'parameterValue': '.2', 'methodKey': 'gpops', 'scale': scale, 'rowCount': '5',
                 'n': '5', 'runIds': '["' + scale + '"]', 'mean_totalRentalCost': value,
                 'ci95_totalRentalCost': '1'} for scale, value in [('200', '100'), ('1000', '500')]]
        with self.assertRaises(ValueError, msg='Scale means cannot reconstruct within-seed covariance or its CI'):
            plot.weighted_pool(rows, ['parameterValue', 'methodKey'], ['mean_totalRentalCost'])

    def test_main_four_and_rmws_comparison_two_are_separate(self):
        rows = [{'methodKey': name} for name in ['nosf', 'rmws', 'gpops', 'smwdsa', 'rmws-published']]
        self.assertEqual(['nosf', 'rmws', 'gpops', 'smwdsa'], list(plot.method_rows(rows)))
        self.assertEqual(['rmws', 'rmws-published'], list(plot.method_rows(rows, methods=['rmws', 'rmws-published'])))
        self.assertEqual('#12C2D8', plot.METHOD_COLORS['nosf'])
        self.assertEqual('#FFE15B', plot.METHOD_COLORS['rmws'])
        self.assertEqual('#F05A28', plot.METHOD_COLORS['gpops'])
        self.assertEqual('#8B5CF6', plot.METHOD_COLORS['smwdsa'])
        self.assertEqual({name: name for name in ['nosf', 'rmws', 'gpops', 'smwdsa']},
                         {name: plot.METHOD_LABELS[name] for name in ['nosf', 'rmws', 'gpops', 'smwdsa']})

    def test_ratio_means_and_cis_use_the_same_percent_conversion(self):
        row = {'mean_positiveTimeViolationRatio': '.02', 'ci95_positiveTimeViolationRatio': '.003',
               'mean_countViolationRatio': '.10', 'ci95_countViolationRatio': '.025',
               'mean_successRatePercent': '90', 'ci95_successRatePercent': '2.5'}
        self.assertAlmostEqual(2, plot.display_value(row, 'mean_positiveTimeViolationRatio'))
        self.assertAlmostEqual(.3, plot.ci95_for_metric(row, 'mean_positiveTimeViolationRatio'))
        self.assertAlmostEqual(10, plot.display_value(row, 'mean_countViolationRatio'))
        self.assertAlmostEqual(2.5, plot.ci95_for_metric(row, 'mean_countViolationRatio'))
        self.assertAlmostEqual(90, plot.display_value(row, 'mean_successRatePercent'))
        self.assertAlmostEqual(2.5, plot.ci95_for_metric(row, 'mean_successRatePercent'))
        row['ci95_countViolationRatio'] = '0'
        self.assertEqual(0, plot.ci95_for_metric(row, 'mean_countViolationRatio'), 'A genuine zero CI must remain distinguishable from missing uncertainty')

    def test_missing_metric_and_missing_ci_are_errors(self):
        with self.assertRaises(ValueError): plot.display_value({}, 'mean_totalRentalCost')
        with self.assertRaises(ValueError): plot.ci95_for_metric({'mean_totalRentalCost': '1'}, 'mean_totalRentalCost')
        with self.assertRaises(ValueError): plot.display_value({'mean_totalRentalCost': 'not-a-number'}, 'mean_totalRentalCost')

    def test_actual_line_artists_include_precomputed_errorbars(self):
        plot.configure_style()
        fig, ax = plot.plt.subplots()
        try:
            rows = [{'methodKey': method, 'parameterValue': value, 'mean_totalRentalCost': '10',
                     'ci95_totalRentalCost': '2'} for method in ['nosf', 'rmws', 'gpops', 'smwdsa'] for value in ['.1', '.2']]
            plot.draw_line_panel(ax, rows, 'parameterValue', 'mean_totalRentalCost', 'Test', 'Cost', 'α')
            errors = [item for item in ax.containers if isinstance(item, plot.mpl.container.ErrorbarContainer)]
            self.assertEqual(4, len(errors), 'Each method line must retain its seed-block CI')
        finally:
            plot.plt.close(fig)

    def test_axis_does_not_clip_the_precomputed_interval_below_zero(self):
        fig, ax = plot.plt.subplots()
        try:
            rows = [{'methodKey': method, 'scale': '30', 'mean_totalRentalCost': '1',
                     'ci95_totalRentalCost': '2'} for method in ['nosf', 'rmws', 'gpops', 'smwdsa']]
            plot.draw_grouped_bar_panel(ax, rows, 'scale', 'mean_totalRentalCost', 'Test', 'Cost', 'Scale')
            self.assertLessEqual(ax.get_ylim()[0], -1, 'Axis limits silently clipped the lower Student-t interval')
        finally:
            plot.plt.close(fig)


class PlotSyntheticExportTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.build = tempfile.TemporaryDirectory(prefix='gpops-synthetic-plot-contract-')
        cls.addClassCleanup(cls.build.cleanup)
        cls.output = Path(cls.build.name)
        fixture = load_module('analysis_plot_fixture', ROOT / 'tests/test_analyze_unified.py')
        plan, records = fixture.full_synthetic_fixture()
        modes = {run['runId']: run['mode'] for run in plan['runs']}
        counters = {'enabled': True, 'resourceDecisionDenominator': 5, 'candidatePoolDenominator': 10,
                    'nonzeroOpportunityCandidateCount': 4, 'nonzeroOpportunityDecisionCount': 2,
                    'sameStateComparisonDenominator': 5, 'sameStateChosenResourceChangeCount': 1,
                    'preservedExistingVmDecisionDenominator': 1, 'readyHigherPressureTaskVmPairDenominator': 2,
                    'laterReuseTaskVmPairCount': 1, 'laterReusePreservedDecisionCount': 1}
        for record in records:
            if modes[record['runId']] == 'mechanism': record['opportunityMechanism'] = copy.deepcopy(counters)
        report = fixture.analysis.analyze(plan, records, cls.output)
        report['syntheticFixture'] = True
        (cls.output / 'statistics/analysis_manifest.json').write_text(json.dumps(report))
        (cls.output / 'plan.json').write_text(json.dumps(plan))

    def generator(self):
        function = getattr(plot, 'generate_figures', None)
        self.assertTrue(callable(function), 'A callable explicit-directory plotting entry point is required')
        return function

    def test_complete_synthetic_export_has_strict_pools_and_traceable_points(self):
        destination = self.output / 'synthetic_figures'
        self.generator()(self.output / 'paper_tables', destination, allow_synthetic=True, formats=('png',), raster_dpi=80)
        expected = {'gpops_main_scale_publication', 'gpops_alpha_sensitivity_publication',
            'gpops_beta_sensitivity_publication', 'gpops_gamma_sensitivity_publication',
            'gpops_arrival_sensitivity_publication', 'gpops_ablation_delta_publication',
            'gpops_resource_runtime_publication', 'gpops_runtime_overhead_publication',
            'gpops_cost_deadline_pareto_publication', 'rmws_comparison_main_scale_publication',
            'rmws_comparison_alpha_sensitivity_publication', 'rmws_comparison_beta_sensitivity_publication',
            'rmws_comparison_gamma_sensitivity_publication', 'rmws_comparison_arrival_sensitivity_publication',
            'gpops_flows_delta_publication', 'gpops_task_weights_delta_publication',
            'gpops_resource_weights_delta_publication', 'gpops_joint_weights_delta_publication',
            'gpops_cost_gate_delta_publication', 'gpops_overhead_latency_publication',
            'gpops_overhead_pressure_publication', 'gpops_opportunity_mechanism_publication'}
        self.assertEqual(expected, {path.stem for path in destination.glob('*.png')})
        for stem in expected:
            with self.subTest(stem=stem):
                self.assertTrue((destination / 'data' / (stem + '.csv')).exists())
                metadata = json.loads((destination / (stem + '.provenance.json')).read_text())
                self.assertTrue(metadata['syntheticFixture'])
                self.assertTrue(metadata['sourceRunIds'])
        with (destination / 'data/gpops_main_scale_publication.csv').open() as handle: main = list(csv.DictReader(handle))
        self.assertEqual({'nosf', 'rmws', 'gpops', 'smwdsa'}, {row['methodKey'] for row in main})
        self.assertTrue(all(row['n'] == '10' and json.loads(row['runIds']) for row in main))
        self.assertTrue(all(row['ci95_totalRentalCost'] != '' for row in main))
        with (destination / 'data/rmws_comparison_main_scale_publication.csv').open() as handle: comparison = list(csv.DictReader(handle))
        self.assertEqual({'rmws', 'rmws-published'}, {row['methodKey'] for row in comparison})
        with (destination / 'data/gpops_alpha_sensitivity_publication.csv').open() as handle: alpha = list(csv.DictReader(handle))
        self.assertTrue(all(row['n'] == '5' and row['scale'] == 'pooled' for row in alpha))
        with (destination / 'data/gpops_ablation_delta_publication.csv').open() as handle: ablation = list(csv.DictReader(handle))
        self.assertIn('ci95_deltaSuccessRateVsFullGpops', ablation[0], 'Exact paired success-CI sign reversal must be explicit in plotted data')
        self.assertTrue(all(float(row['ci95_deltaSuccessRateVsFullGpops']) == float(row['ci95_deltaCountViolationVsFullGpops']) for row in ablation))
        with (destination / 'data/gpops_opportunity_mechanism_publication.csv').open() as handle: mechanism = list(csv.DictReader(handle))
        self.assertTrue(all(row['candidatePoolDenominator'] == '10' for row in mechanism))
        self.assertTrue(all(row['sameStateComparisonDenominator'] == '5' for row in mechanism))
        captions = (destination / 'GPOPS_FIGURE_CAPTIONS.md').read_text()
        self.assertIn('SYNTHETIC', captions)
        self.assertIn('Student', captions)
        self.assertNotIn('displayed main paper methods are NOSF, RMWS, and GPOPS', captions)

    def test_synthetic_data_requires_explicit_mode(self):
        with self.assertRaises(ValueError):
            self.generator()(self.output / 'paper_tables', self.output / 'not_formal')

    def test_legacy_tables_without_new_analysis_provenance_are_rejected(self):
        with tempfile.TemporaryDirectory(prefix='gpops-legacy-plot-reject-') as temporary:
            root = Path(temporary); tables = root / 'paper_tables'; tables.mkdir()
            (tables / 'table_main_by_scale.csv').write_text('methodKey,scale,mean_totalRentalCost\nnosf-original,30,1\n')
            with self.assertRaises(ValueError):
                self.generator()(tables, root / 'figures')
            self.assertFalse((root / 'figures').exists())

    def test_missing_required_metric_is_rejected_before_writing_figures(self):
        with tempfile.TemporaryDirectory(prefix='gpops-missing-plot-field-') as temporary:
            root = Path(temporary)
            shutil.copytree(self.output / 'paper_tables', root / 'paper_tables')
            shutil.copytree(self.output / 'statistics', root / 'statistics')
            shutil.copy2(self.output / 'plan.json', root / 'plan.json')
            path = root / 'paper_tables/table_main_by_scale.csv'
            with path.open() as handle:
                reader = csv.DictReader(handle); fields = reader.fieldnames; rows = list(reader)
            rows[0]['mean_totalRentalCost'] = ''
            with path.open('w', newline='') as handle:
                writer = csv.DictWriter(handle, fields); writer.writeheader(); writer.writerows(rows)
            with self.assertRaises(ValueError):
                self.generator()(root / 'paper_tables', root / 'figures', allow_synthetic=True, formats=('png',), raster_dpi=80)
            self.assertFalse((root / 'figures').exists())


if __name__ == '__main__':
    unittest.main()
